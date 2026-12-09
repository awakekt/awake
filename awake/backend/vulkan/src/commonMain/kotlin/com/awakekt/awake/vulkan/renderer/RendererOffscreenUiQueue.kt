/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.imagepass.ImagePassPlacement
import com.awakekt.awake.render.passes2d.DrawRun
import com.awakekt.awake.render.passes2d.SharedUiRenderFeature
import com.awakekt.awake.render.passes2d.UiRun
import com.awakekt.awake.render.passes2d.UiRunCoalescer
import com.awakekt.awake.render.passes2d.uploadUiRuns
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.material.Material
import com.awakekt.awake.vulkan.pipeline.UiPipelineSet
import com.awakekt.awake.vulkan.pipeline.VulkanImagePassParentTarget
import com.awakekt.awake.vulkan.pipeline.VulkanUiRunRecorder
import com.awakekt.awake.vulkan.texture.OffscreenRenderTarget
import com.awakekt.awake.vulkan.ui.DynamicMesh

/**
 * Stages [primitives] and [imagePasses] for offscreen UI [target] and queues the render pass for
 * inline recording into the active frame command buffer without clobbering [Renderer.uiRuns] or
 * stalling on a fence.
 */
internal fun Renderer.enqueueDrawUiToTexture(
    target: RenderTarget,
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
) {
    val offscreen = target as OffscreenRenderTarget
    waitForCurrentFrameResourceSlot()
    val frameIndex = swapchainManager.currentFrame
    val alreadyWritten = pendingOffscreenUiPasses.any { it.outputTarget === offscreen }
    val slots = if (alreadyWritten) {
        bufferPools.offscreenOverflowUiSlotsFor(pendingOffscreenOverflowSlots++)
    } else {
        bufferPools.uiSlotsFor(offscreen)
    }
    val staged = UiRunCoalescer.coalesce(
        primitives = primitives,
        maxQuadsPerRun = Renderer.MAX_UI_QUADS,
        retained = uiRunCache,
        imagePasses = imagePasses,
        snapshotSupported = true,
        targetContext = imagePassTargetContext(offscreen),
        pool = null,
    )
    val runs = uploadUiRuns(
        staged = staged,
        uploader = VulkanUiMeshUploader(this, slots, frameIndex),
        defaultFont = font,
    )
    if (swapchainManager.imageViews.isNotEmpty()) ensureUiQuadPipeline()
    ensureOffscreenQuadPipeline()
    ensureOffscreenUiResourcesForRuns(runs)
    pendingOffscreenUiPasses.add(PendingOffscreenUiPass.DrawUi(offscreen, runs, frameIndex))
    if (swapchainManager.images.isEmpty()) flushPendingOffscreenUiPassesSynchronously()
}

/**
 * Validates and queues a two-target UI composite pass for inline recording into the active frame
 * command buffer without stalling on a fence.
 */
internal fun Renderer.enqueueCompositeUiTargets(
    destination: RenderTarget,
    source: RenderTarget,
    output: RenderTarget,
    mode: UiTargetCompositeMode,
) {
    val destinationTarget = destination as OffscreenRenderTarget
    val sourceTarget = source as OffscreenRenderTarget
    val outputTarget = output as OffscreenRenderTarget
    val sameSize = destinationTarget.width == sourceTarget.width &&
        sourceTarget.width == outputTarget.width &&
        destinationTarget.height == sourceTarget.height &&
        sourceTarget.height == outputTarget.height
    require(sameSize) {
        "UI target composites require equal source, destination, and output dimensions."
    }
    require(outputTarget !== destinationTarget && outputTarget !== sourceTarget) {
        "UI target composite output must not alias a sampled input target."
    }
    waitForCurrentFrameResourceSlot()
    ensureTargetCompositePipeline()
    pendingOffscreenUiPasses.add(
        PendingOffscreenUiPass.Composite(
            destination = destinationTarget,
            source = sourceTarget,
            outputTarget = outputTarget,
            mode = mode,
            frameIndex = swapchainManager.currentFrame,
        ),
    )
    if (swapchainManager.images.isEmpty()) flushPendingOffscreenUiPassesSynchronously()
}

/**
 * Records all queued offscreen UI passes into [commandBuffer] in submission order, transitioning
 * each output target to `SHADER_READ_ONLY_OPTIMAL` so subsequent blur, composite, and overlay
 * passes sample it without a CPU fence stall.
 */
internal fun Renderer.recordPendingOffscreenUiPasses(
    commandBuffer: Long,
    frameIndex: Int,
    countAsInline: Boolean,
) {
    if (pendingOffscreenUiPasses.isEmpty()) return
    var textureSlotCursor = 0
    var compositeSlotCursor = 0
    for (index in pendingOffscreenUiPasses.indices) {
        when (val pass = pendingOffscreenUiPasses[index]) {
            is PendingOffscreenUiPass.DrawUi -> {
                textureSlotCursor += recordDeferredDrawUiPass(
                    commandBuffer = commandBuffer,
                    frameIndex = frameIndex,
                    pass = pass,
                    textureSlotOffset = textureSlotCursor,
                )
            }
            is PendingOffscreenUiPass.Composite -> {
                recordDeferredCompositePass(
                    commandBuffer = commandBuffer,
                    frameIndex = frameIndex,
                    pass = pass,
                    compositeSlotIndex = compositeSlotCursor++,
                )
            }
        }
        if (countAsInline) inlineOffscreenUiPassesRecorded += 1L
    }
    clearPendingOffscreenUiPasses()
}

/** Synchronously flushes queued offscreen UI passes when a caller reads back or tears down before `draw()`. */
internal fun Renderer.flushPendingOffscreenUiPassesSynchronously() {
    if (pendingOffscreenUiPasses.isEmpty()) return
    val frameIndex = swapchainManager.currentFrame
    runOffscreenCommands { commandBuffer ->
        imagePassExecutor.beginFrame(frameIndex)
        recordPendingOffscreenUiPasses(commandBuffer, frameIndex, countAsInline = false)
    }
}

internal fun Renderer.clearPendingOffscreenUiPasses() {
    pendingOffscreenUiPasses.clear()
    pendingOffscreenOverflowSlots = 0
}

/** Flushes queued passes synchronously if any pending pass writes or samples [target]. */
internal fun Renderer.flushPendingOffscreenUiPassesIfReferencing(target: OffscreenRenderTarget) {
    if (pendingOffscreenUiPasses.any { it.referencesTarget(target) }) {
        flushPendingOffscreenUiPassesSynchronously()
    }
}

/** Flushes queued passes synchronously if any pending pass samples a material or image view being destroyed. */
internal fun Renderer.flushPendingOffscreenUiPassesIfReferencing(imageViewHandle: Long, material: Material?) {
    if ((imageViewHandle != 0L || material != null) &&
        pendingOffscreenUiPasses.any { it.referencesMaterial(imageViewHandle, material) }
    ) {
        flushPendingOffscreenUiPassesSynchronously()
    }
}

private fun beginTransparentOffscreenPass(
    commandBuffer: Long,
    clearPass: Long,
    target: OffscreenRenderTarget,
) {
    target.prepareForColorAttachment(commandBuffer)
    // A graphics layer is sampled over the parent UI, so its untouched pixels must stay
    // transparent rather than inherit the application's scene clear colour.
    VulkanCommands.vkCmdBeginRenderPassColor(
        commandBuffer,
        clearPass,
        target.colorFramebuffer(clearPass),
        target.width,
        target.height,
        0f,
        0f,
        0f,
        0f,
    )
    VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, target.width.toFloat(), target.height.toFloat(), 0f, 1f)
    VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, target.width, target.height)
}

private fun Renderer.recordDeferredDrawUiPass(
    commandBuffer: Long,
    frameIndex: Int,
    pass: PendingOffscreenUiPass.DrawUi,
    textureSlotOffset: Int,
): Int {
    val offscreen = pass.outputTarget
    val clearPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)
    val pipelines = UiPipelineSet(
        quad = requireNotNull(offscreenQuadRenderPipeline),
        glyph = offscreenGlyphRenderPipeline,
        textures = offscreenTextureRenderPipelines,
        roundedQuad = offscreenRoundedQuadRenderPipeline,
        fontAtlases = fontAtlases,
        decoratedGlyph = offscreenDecoratedGlyphRenderPipeline,
    )
    val parentTarget = VulkanImagePassParentTarget(
        framebuffer = offscreen.colorFramebuffer(clearPass),
        colorImage = offscreen.colorImage,
        colorImageView = offscreen.colorImageView,
        colorFormat = swapchainManager.imageFormat,
        width = offscreen.width,
        height = offscreen.height,
        isOffscreen = true,
        finalRenderPass = clearPass,
        sampleable = true,
    )
    beginTransparentOffscreenPass(commandBuffer, clearPass, offscreen)
    val recorder = VulkanUiRunRecorder(
        commandBuffer = commandBuffer,
        frameIndex = frameIndex,
        stats = statsCounter,
        pipelines = pipelines,
        textureMeshForPrimitive = bufferPools::offscreenTextureMeshForPrimitive,
        onExecuteImagePass = { chain, hasMoreImagePasses ->
            imagePassExecutor.executeImagePass(
                commandBuffer = commandBuffer,
                frameIndex = frameIndex,
                parentTarget = parentTarget,
                chain = chain,
                hasMoreImagePasses = hasMoreImagePasses,
                stats = statsCounter,
            )
        },
        surfaceWidth = offscreen.width,
        surfaceHeight = offscreen.height,
        textureSlotOffset = textureSlotOffset,
    )
    SharedUiRenderFeature().recordCommands(
        runs = pass.runs,
        surfaceWidth = offscreen.width,
        surfaceHeight = offscreen.height,
        recorder = recorder,
    )
    Vulkan.vkCmdEndRenderPass(commandBuffer)
    offscreen.transitionToShaderReadOnly(commandBuffer)
    return recorder.textureSlotsConsumed
}

private fun Renderer.recordDeferredCompositePass(
    commandBuffer: Long,
    frameIndex: Int,
    pass: PendingOffscreenUiPass.Composite,
    compositeSlotIndex: Int,
) {
    val pipeline = requireNotNull(uiTargetCompositePipeline)
    val outputTarget = pass.outputTarget
    val clearPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)
    beginTransparentOffscreenPass(commandBuffer, clearPass, outputTarget)
    pipeline.bindTargetComposite(
        commandBuffer = commandBuffer,
        frameIndex = frameIndex,
        drawSlotIndex = compositeSlotIndex,
        sourceSampler = pass.source.sampler,
        sourceImageView = pass.source.colorImageView,
        destinationSampler = pass.destination.sampler,
        destinationImageView = pass.destination.colorImageView,
        mode = pass.mode,
    )
    Vulkan.vkCmdDraw(commandBuffer, 3, 1, 0, 0)
    statsCounter.recordDraw(3)
    Vulkan.vkCmdEndRenderPass(commandBuffer)
    outputTarget.transitionToShaderReadOnly(commandBuffer)
}

private fun Renderer.ensureOffscreenUiResourcesForRuns(runs: List<UiRun<DynamicMesh>>) {
    var ensuredGlyph = false
    var ensuredDecoratedGlyph = false
    var ensuredRoundedQuad = false
    for (index in runs.indices) {
        when (val run = runs[index]) {
            is DrawRun.GlyphRun -> {
                ensureFontAtlas(run.font)
                if (!ensuredGlyph) {
                    ensureOffscreenGlyphPipeline()
                    ensuredGlyph = true
                }
                if (run.decorated && !ensuredDecoratedGlyph) {
                    ensureOffscreenDecoratedGlyphPipeline()
                    ensuredDecoratedGlyph = true
                }
            }
            is DrawRun.TextureRun -> {
                val primitives = run.primitives
                for (i in primitives.indices) {
                    ensureOffscreenTexturePipeline(primitives[i].compositeMode)
                }
            }
            is DrawRun.RoundedQuadRun -> if (!ensuredRoundedQuad) {
                ensureOffscreenRoundedQuadPipeline()
                ensuredRoundedQuad = true
            }
            is DrawRun.QuadRun,
            is DrawRun.ClipRun,
            is DrawRun.ImagePassRun,
            -> Unit
        }
    }
}
