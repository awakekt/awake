/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.passes2d.DrawRun
import com.awakekt.awake.render.renderer.GpuFramePart
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.pipeline.VulkanImagePassParentTarget

/**
 * Draws a scaled frame's scene onto the swapchain image: with its UI in the same pass when
 * [recordUpscaleAndUi] can, else alone, cleared first, for the UI pass after it. Returns whether the
 * UI was recorded.
 */
@Suppress("LongParameterList")
internal fun Renderer.recordScaledOutput(
    commandBuffer: Long,
    frameIndex: Int,
    acquiredImageIndex: Int,
    upscale: ImagePassChain,
    outputWidth: Int,
    outputHeight: Int,
    context: VulkanFrameContext,
    environment: GpuEnvironmentState,
    timer: GpuFrameTimer?,
): Boolean {
    val shared = recordUpscaleAndUi(commandBuffer, frameIndex, acquiredImageIndex, upscale, outputWidth, outputHeight, context, environment, timer)
    if (!shared) {
        recordSwapchainPostPasses(
            commandBuffer = commandBuffer,
            frameIndex = frameIndex,
            acquiredImageIndex = acquiredImageIndex,
            chain = upscale,
            clearDestination = true,
            environment = environment,
        )
    }
    return shared
}

/**
 * A scaled frame's upscale and UI in one render pass on the swapchain image (#1709): it clears,
 * draws [upscale], then the UI, and ends ready to present. Recorded separately, they took three
 * native-size passes: a clear the image pass ended at once, the upscale on a reload, and the UI on
 * another reload. A tile-based GPU wrote the whole image three times and read it back twice.
 *
 * Returns false, recording nothing, when the frame needs the separate passes:
 * - no UI pipeline exists yet, so there is no UI framebuffer;
 * - the UI holds an image pass, which ends and begins the pass itself;
 * - [upscale] reads its destination or draws through a transient target.
 *
 * The frame timer's upscale mark is written inside the pass, between the two. On a tile-based GPU,
 * work inside one render pass may not finish in order, so the upscale and UI parts are best read
 * together there.
 */
@Suppress("LongParameterList")
internal fun Renderer.recordUpscaleAndUi(
    commandBuffer: Long,
    frameIndex: Int,
    acquiredImageIndex: Int,
    upscale: ImagePassChain,
    outputWidth: Int,
    outputHeight: Int,
    context: VulkanFrameContext,
    environment: GpuEnvironmentState,
    timer: GpuFrameTimer?,
): Boolean {
    val swapchain = swapchainManager
    val hasUiDraws = uiRenderPipeline != null && uiRuns.isNotEmpty()
    val framebuffer = uiFramebuffers.getOrNull(acquiredImageIndex)
        ?: if (!hasUiDraws) ensureSwapchainColorFramebuffers().getOrNull(acquiredImageIndex) else null
    val colorImage = swapchain.images.getOrNull(acquiredImageIndex)
    val colorImageView = swapchain.imageViews.getOrNull(acquiredImageIndex)
    val merges = framebuffer != null && colorImage != null && colorImageView != null &&
        (!hasUiDraws || uiRuns.none { it is DrawRun.ImagePassRun }) &&
        imagePassExecutor.drawsOnlyOnActiveTarget(upscale)
    if (!merges) return false
    val overwrites = imagePassExecutor.overwritesFullTarget(upscale)
    val renderPass = if (overwrites) {
        imagePassExecutor.ensureSwapchainPresentDontCareRenderPass(swapchain.imageFormat)
    } else {
        imagePassExecutor.ensureSwapchainPresentRenderPass(swapchain.imageFormat)
    }
    statsCounter.recordPass()
    beginSwapchainColorPass(commandBuffer, renderPass, framebuffer, overwrites, environment)
    imagePassExecutor.recordInOpenPass(
        commandBuffer = commandBuffer,
        frameIndex = frameIndex,
        parentTarget = VulkanImagePassParentTarget(
            framebuffer = framebuffer,
            colorImage = colorImage,
            colorImageView = colorImageView,
            colorFormat = swapchain.imageFormat,
            width = swapchain.extent.width,
            height = swapchain.extent.height,
            isOffscreen = false,
            finalRenderPass = renderPass,
            sampleable = swapchain.sampleable,
        ),
        chain = upscale,
        renderPass = renderPass,
        stats = statsCounter,
    )
    timer?.mark(commandBuffer, frameIndex, GpuFramePart.Upscale)
    if (hasUiDraws) {
        VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, outputWidth.toFloat(), outputHeight.toFloat(), 0f, 1f)
        VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, outputWidth, outputHeight)
        recordSharedPassFeatures(RenderPassSlot.Ui, context)
    }
    Vulkan.vkCmdEndRenderPass(commandBuffer)
    return true
}

internal fun Renderer.beginSwapchainColorPass(
    commandBuffer: Long,
    renderPass: Long,
    framebuffer: Long,
    overwritesFullTarget: Boolean,
    environment: GpuEnvironmentState,
) {
    val width = swapchainManager.extent.width
    val height = swapchainManager.extent.height
    if (overwritesFullTarget) {
        VulkanCommands.vkCmdBeginRenderPassEmpty(
            commandBuffer = commandBuffer,
            renderPass = renderPass,
            framebuffer = framebuffer,
            width = width,
            height = height,
        )
    } else {
        val clearRgba = environment.clearColorOr(clearColor)
        VulkanCommands.vkCmdBeginRenderPassColor(
            commandBuffer = commandBuffer,
            renderPass = renderPass,
            framebuffer = framebuffer,
            width = width,
            height = height,
            r = clearRgba.r,
            g = clearRgba.g,
            b = clearRgba.b,
            a = clearRgba.a,
        )
    }
}
