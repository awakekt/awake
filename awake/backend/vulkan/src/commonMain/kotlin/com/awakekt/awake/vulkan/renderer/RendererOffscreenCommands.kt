/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.enums.VkCommandBufferLevel
import com.awakekt.awake.vulkan.enums.flags.VkCommandBufferUsageFlagBits
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.models.info.VkCommandBufferAllocateInfo
import com.awakekt.awake.vulkan.models.info.VkFenceCreateInfo

/** Reuses one transfer-pool command buffer and fence for synchronous offscreen work. */
internal fun Renderer.runOffscreenCommands(measureGpuTime: Boolean = true, block: (Long) -> Unit) {
    // The submitted work shares the offscreen frame's slots with this.
    awaitSubmittedOffscreenCommands()
    synchronousOffscreenCommandSubmits += 1L
    if (offscreenCommandBuffer == 0L) {
        offscreenCommandBuffer = allocateOffscreenCommandBuffer()
        offscreenFence = Vulkan.vkCreateFence(device, VkFenceCreateInfo())
    }
    val (timing, uploadChunks) = recordAndSubmit(offscreenCommandBuffer, offscreenFence, measureGpuTime, block)
    try {
        VulkanCommands.vkWaitForFence(device, offscreenFence, Long.MAX_VALUE)
        timing?.let { gpuFrameTimer?.completeOffscreen(it) }
    } finally {
        transferContext.uploadBatcher.recycleChunks(uploadChunks)
    }
}

/**
 * [runOffscreenCommands] without the wait: the work is submitted and this returns, so the CPU goes
 * on with its frame while the GPU renders. Work submitted later on the queue still runs after it.
 *
 * At most one such submission is outstanding. The next one, and any synchronous offscreen work,
 * waits for it first: they share the offscreen frame's command buffer slots and cascade matrices.
 */
internal fun Renderer.submitOffscreenCommands(
    frameSlot: Int = swapchainManager.currentFrame,
    block: (Long) -> Unit,
) {
    awaitSubmittedOffscreenCommands()
    if (submittedOffscreenCommandBuffer == 0L) {
        submittedOffscreenCommandBuffer = allocateOffscreenCommandBuffer()
        submittedOffscreenFence = Vulkan.vkCreateFence(device, VkFenceCreateInfo())
    }
    val (timing, uploadChunks) = recordAndSubmit(submittedOffscreenCommandBuffer, submittedOffscreenFence, true, block)
    submittedOffscreenTiming = timing
    submittedOffscreenUploadChunks = uploadChunks
    submittedOffscreenFrame = frameSlot
}

/** Waits for the outstanding [submitOffscreenCommands] work, if any. */
internal fun Renderer.awaitSubmittedOffscreenCommands() {
    if (submittedOffscreenFrame < 0) return
    VulkanCommands.vkWaitForFence(device, submittedOffscreenFence, Long.MAX_VALUE)
    submittedOffscreenTiming?.let { gpuFrameTimer?.completeOffscreen(it) }
    submittedOffscreenTiming = null
    transferContext.uploadBatcher.recycleChunks(submittedOffscreenUploadChunks)
    submittedOffscreenUploadChunks = emptyList()
    submittedOffscreenFrame = NO_SUBMITTED_OFFSCREEN_FRAME
}

/**
 * Waits for outstanding offscreen work that wrote [frameIndex]'s uniform and instance slots, before
 * those slots are rewritten. Work prepared on the dedicated offscreen slot (`commandBuffers.size`)
 * or on another frame slot is left running (#1687, #1709).
 */
internal fun Renderer.awaitSubmittedOffscreenCommandsFor(frameIndex: Int) {
    if (submittedOffscreenFrame == frameIndex) {
        offscreenWaitsForFrame += 1L
        awaitSubmittedOffscreenCommands()
    }
}

internal const val NO_SUBMITTED_OFFSCREEN_FRAME = -1

private fun Renderer.allocateOffscreenCommandBuffer(): Long = Vulkan.vkAllocateCommandBuffers(
    device,
    VkCommandBufferAllocateInfo(
        commandPool = transferContext.commandPool.handle,
        level = VkCommandBufferLevel.VK_COMMAND_BUFFER_LEVEL_PRIMARY,
        commandBufferCount = 1,
    ),
)

/** Records any queued mesh/texture uploads into [commandBuffer], binding staging lifetime to the active pass. */
internal fun Renderer.flushPendingUploadsInto(commandBuffer: Long) {
    val offscreenCollector = activeOffscreenUploadChunks
    if (offscreenCollector != null) {
        offscreenCollector.addAll(transferContext.uploadBatcher.recordPendingInto(commandBuffer))
    } else {
        transferContext.uploadBatcher.recordPendingForFrame(commandBuffer)
    }
}

private fun Renderer.recordAndSubmit(
    commandBuffer: Long,
    fence: Long,
    measureGpuTime: Boolean,
    block: (Long) -> Unit,
): Pair<Long?, List<com.awakekt.awake.vulkan.commands.UploadBatcher.StagingChunk>> {
    Vulkan.vkResetCommandBuffer(commandBuffer, 0)
    VulkanCommands.vkBeginCommandBuffer(
        commandBuffer,
        VkCommandBufferUsageFlagBits.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT.value,
    )
    val uploadChunks = ArrayList(transferContext.uploadBatcher.recordPendingInto(commandBuffer))
    val timing = if (measureGpuTime) gpuFrameTimer?.beginOffscreen(commandBuffer) else null
    activeOffscreenUploadChunks = uploadChunks
    try {
        block(commandBuffer)
    } finally {
        activeOffscreenUploadChunks = null
    }
    timing?.let { gpuFrameTimer?.endOffscreen(commandBuffer, it) }
    Vulkan.vkEndCommandBuffer(commandBuffer)

    VulkanCommands.vkResetFence(device, fence)
    graphicsDevice.queueLock.withLock {
        VulkanCommands.vkQueueSubmitSingle(
            queue = graphicsQueue,
            commandBuffer = commandBuffer,
            waitSemaphore = 0L,
            waitStageMask = 0,
            signalSemaphore = 0L,
            fence = fence,
        )
    }
    return timing to uploadChunks
}
