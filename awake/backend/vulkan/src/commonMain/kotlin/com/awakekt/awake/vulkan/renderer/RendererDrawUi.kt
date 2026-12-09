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
import com.awakekt.awake.render.passes2d.UiMeshUploader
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
 * UI overlay primitive staging and headless rendering for the Vulkan backend.
 */

/**
 * Stages this frame's UI overlay content by coalescing [primitives] and uploading to dynamic meshes.
 * [font] samples the glyphs that carry no font of their own; every font a glyph run samples has its
 * atlas uploaded here, once, so recording only binds it.
 */
internal fun Renderer.performDrawUi(
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
    snapshotSupportedOverride: Boolean? = null,
    target: RenderTarget? = null,
) {
    waitForCurrentFrameResourceSlot()
    val snapshotSupported = snapshotSupportedOverride
        ?: (swapchainManager.imageViews.isEmpty() || swapchainManager.sampleable)
    val staged = UiRunCoalescer.coalesce(
        primitives = primitives,
        maxQuadsPerRun = Renderer.MAX_UI_QUADS,
        retained = uiRunCache,
        imagePasses = imagePasses,
        snapshotSupported = snapshotSupported,
        targetContext = imagePassTargetContext(target),
        // Only the once-per-frame swapchain overlay (no target) reuses the pooled arrays; an
        // offscreen pass stages fresh so it never ping-pongs the overlay's buffers out of step.
        pool = if (target == null) uiRunArrayPool else null,
    )
    uiRuns = uploadUiRuns(
        staged = staged,
        uploader = VulkanUiMeshUploader(this, bufferPools.uiSlotsFor(target), swapchainManager.currentFrame),
        defaultFont = font,
    )
    val ensurePipelines = swapchainManager.imageViews.isNotEmpty()
    if (ensurePipelines) ensureUiQuadPipeline()
    ensureUiRunResources(ensurePipelines = ensurePipelines, offscreen = false)
}

/**
 * Uploads font atlases for every glyph run and lazily builds only the UI pipelines actually
 * referenced by this frame's already-coalesced [Renderer.uiRuns], allocating nothing.
 */
private fun Renderer.ensureUiRunResources(ensurePipelines: Boolean, offscreen: Boolean) {
    if (!ensurePipelines) {
        ensureGlyphRunAtlases()
        return
    }
    var ensuredGlyph = false
    var ensuredDecoratedGlyph = false
    var ensuredRoundedQuad = false
    for (index in uiRuns.indices) {
        when (val run = uiRuns[index]) {
            is DrawRun.GlyphRun -> {
                ensureFontAtlas(run.font)
                if (!ensuredGlyph) {
                    ensureUiGlyphPipeline(offscreen = offscreen, decorated = false)
                    ensuredGlyph = true
                }
                if (run.decorated && !ensuredDecoratedGlyph) {
                    ensureUiGlyphPipeline(offscreen = offscreen, decorated = true)
                    ensuredDecoratedGlyph = true
                }
            }
            is DrawRun.TextureRun -> ensureUiTexturePipelines(run, offscreen)
            is DrawRun.RoundedQuadRun -> if (!ensuredRoundedQuad) {
                if (offscreen) ensureOffscreenRoundedQuadPipeline() else ensureRoundedQuadPipeline()
                ensuredRoundedQuad = true
            }
            is DrawRun.QuadRun,
            is DrawRun.ClipRun,
            is DrawRun.ImagePassRun,
            -> Unit
        }
    }
}

private fun Renderer.ensureGlyphRunAtlases() {
    for (index in uiRuns.indices) {
        val run = uiRuns[index]
        if (run is DrawRun.GlyphRun) ensureFontAtlas(run.font)
    }
}

private fun Renderer.ensureUiGlyphPipeline(offscreen: Boolean, decorated: Boolean) {
    when {
        offscreen && decorated -> ensureOffscreenDecoratedGlyphPipeline()
        offscreen -> ensureOffscreenGlyphPipeline()
        decorated -> ensureDecoratedGlyphPipeline()
        else -> ensureGlyphPipeline()
    }
}

private fun Renderer.ensureUiTexturePipelines(run: DrawRun.TextureRun, offscreen: Boolean) {
    val runPrimitives = run.primitives
    for (primitiveIndex in runPrimitives.indices) {
        val mode = runPrimitives[primitiveIndex].compositeMode
        if (offscreen) ensureOffscreenTexturePipeline(mode) else ensureTextureQuadPipeline(mode)
    }
}

/**
 * Removes the staged textures that sample [target], which is being destroyed. Staged UI is
 * recorded at the next `draw`, so a target freed in between, such as a canvas View of a scene
 * being switched away, would otherwise have its freed image view and sampler written into a
 * descriptor set.
 */
internal fun Renderer.dropStagedUiSampling(target: OffscreenRenderTarget) {
    dropStagedUiSampling(imageViewHandle = target.colorImageView, material = null)
}

/**
 * Removes staged UI textures that sample [material], which is being destroyed. Prevents a scene
 * switch or idle texture eviction between `drawUi` and the next `draw` from recording descriptors
 * pointing at a retired material or its owned textures.
 */
internal fun Renderer.dropStagedUiSampling(material: Material) {
    dropStagedUiSampling(imageViewHandle = material.imageViewHandle, material = material)
}

private fun Renderer.dropStagedUiSampling(imageViewHandle: Long, material: Material?) {
    if (imageViewHandle != 0L) {
        uiTextureRenderPipelines.values.forEach { it.invalidateImageView(imageViewHandle) }
        offscreenTextureRenderPipelines.values.forEach { it.invalidateImageView(imageViewHandle) }
        uiTargetCompositePipeline?.invalidateImageView(imageViewHandle)
        imagePassExecutor.invalidateImageView(imageViewHandle)
    }
    uiRuns = uiRuns.mapNotNull { run ->
        if (run !is DrawRun.TextureRun) return@mapNotNull run
        val kept = run.primitives.filterNot { primitive ->
            val tex = primitive.texture as? Material ?: return@filterNot false
            (material != null && tex === material) || (imageViewHandle != 0L && tex.imageViewHandle == imageViewHandle)
        }
        if (kept.isEmpty()) null else DrawRun.TextureRun(kept)
    }
}

/**
 * Headless/offscreen test hook: renders a full frame's worth of [UiDrawPrimitive]s into [target],
 * through the same shared, paint-order-preserving UI pass the swapchain uses.
 */
@Suppress("LongMethod")
fun Renderer.renderUiToTexture(
    target: RenderTarget,
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
) {
    val offscreen = target as OffscreenRenderTarget
    performDrawUi(primitives, font, imagePasses, snapshotSupportedOverride = true, target = offscreen)
    val frameIndex = swapchainManager.currentFrame

    ensureOffscreenQuadPipeline()
    ensureUiRunResources(ensurePipelines = true, offscreen = true)

    val pipelines = UiPipelineSet(
        quad = requireNotNull(offscreenQuadRenderPipeline),
        glyph = offscreenGlyphRenderPipeline,
        textures = offscreenTextureRenderPipelines,
        roundedQuad = offscreenRoundedQuadRenderPipeline,
        fontAtlases = fontAtlases,
        decoratedGlyph = offscreenDecoratedGlyphRenderPipeline,
    )
    pipelines.quad.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    pipelines.roundedQuad?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    pipelines.glyph?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    pipelines.decoratedGlyph?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    pipelines.textures.values.forEach {
        it.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    }

    val parentTarget = VulkanImagePassParentTarget(
        framebuffer = offscreen.colorFramebuffer(imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)),
        colorImage = offscreen.colorImage,
        colorImageView = offscreen.colorImageView,
        colorFormat = swapchainManager.imageFormat,
        width = offscreen.width,
        height = offscreen.height,
        isOffscreen = true,
        finalRenderPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat),
        sampleable = true,
    )

    runOffscreenCommands { commandBuffer ->
        imagePassExecutor.beginFrame(frameIndex)
        offscreen.prepareForColorAttachment(commandBuffer)
        val clearPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)
        // A graphics layer is sampled over the parent UI, so its untouched pixels must stay
        // transparent rather than inherit the application's scene clear colour.
        VulkanCommands.vkCmdBeginRenderPassColor(
            commandBuffer,
            clearPass,
            offscreen.colorFramebuffer(clearPass),
            offscreen.width,
            offscreen.height,
            0f,
            0f,
            0f,
            0f,
        )
        VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, offscreen.width.toFloat(), offscreen.height.toFloat(), 0f, 1f)
        VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, offscreen.width, offscreen.height)

        SharedUiRenderFeature().recordCommands(
            runs = uiRuns,
            surfaceWidth = offscreen.width,
            surfaceHeight = offscreen.height,
            recorder = VulkanUiRunRecorder(
                commandBuffer = commandBuffer,
                frameIndex = frameIndex,
                stats = statsCounter,
                pipelines = pipelines,
                textureMeshForPrimitive = ::textureMeshForPrimitive,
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
            ),
        )

        Vulkan.vkCmdEndRenderPass(commandBuffer)
        offscreen.transitionToShaderReadOnly(commandBuffer)
    }
}

/** Samples [source] and [destination] into [output] without ever attaching a sampled target. */
internal fun Renderer.performCompositeUiTargets(
    destination: RenderTarget,
    source: RenderTarget,
    output: RenderTarget,
    mode: UiTargetCompositeMode,
) {
    val destinationTarget = destination as OffscreenRenderTarget
    val sourceTarget = source as OffscreenRenderTarget
    val outputTarget = output as OffscreenRenderTarget
    require(
        destinationTarget.width == sourceTarget.width &&
            sourceTarget.width == outputTarget.width &&
            destinationTarget.height == sourceTarget.height &&
            sourceTarget.height == outputTarget.height,
    ) {
        "UI target composites require equal source, destination, and output dimensions."
    }
    require(outputTarget !== destinationTarget && outputTarget !== sourceTarget) {
        "UI target composite output must not alias a sampled input target."
    }
    ensureTargetCompositePipeline()
    val pipeline = requireNotNull(uiTargetCompositePipeline)
    val frameIndex = swapchainManager.currentFrame
    runOffscreenCommands { commandBuffer ->
        outputTarget.prepareForColorAttachment(commandBuffer)
        val clearPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)
        VulkanCommands.vkCmdBeginRenderPassColor(
            commandBuffer,
            clearPass,
            outputTarget.colorFramebuffer(clearPass),
            outputTarget.width,
            outputTarget.height,
            0f,
            0f,
            0f,
            0f,
        )
        VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, outputTarget.width.toFloat(), outputTarget.height.toFloat(), 0f, 1f)
        VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, outputTarget.width, outputTarget.height)
        pipeline.bindTargetComposite(
            commandBuffer = commandBuffer,
            frameIndex = frameIndex,
            sourceSampler = sourceTarget.sampler,
            sourceImageView = sourceTarget.colorImageView,
            destinationSampler = destinationTarget.sampler,
            destinationImageView = destinationTarget.colorImageView,
            mode = mode,
        )
        Vulkan.vkCmdDraw(commandBuffer, 3, 1, 0, 0)
        statsCounter.recordDraw(3)
        Vulkan.vkCmdEndRenderPass(commandBuffer)
        outputTarget.transitionToShaderReadOnly(commandBuffer)
    }
}

/**
 * Headless/offscreen test hook: renders glyph primitives into [target] using the real Vulkan glyph pipeline.
 */
fun Renderer.renderUiGlyphsToTexture(target: RenderTarget, glyphs: List<UiDrawPrimitive.Glyph>, font: UiFont) {
    val offscreen = target as OffscreenRenderTarget
    waitForCurrentFrameResourceSlot()
    val frameIndex = swapchainManager.currentFrame
    ensureOffscreenGlyphPipeline()
    val glyphPipeline = requireNotNull(offscreenGlyphRenderPipeline)
    val atlas = ensureFontAtlas(font)
    glyphPipeline.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())

    val glyphRunMeshes = buildList {
        var chunkStart = 0
        var glyphRunCount = 0
        while (chunkStart < glyphs.size) {
            val chunkEnd = minOf(chunkStart + Renderer.MAX_UI_QUADS, glyphs.size)
            val mesh = bufferPools.uiSlotsFor(offscreen).glyphMesh(glyphRunCount)
            val run = UiRunCoalescer.buildGlyphRun(glyphs.subList(chunkStart, chunkEnd))
            mesh.update(frameIndex, run.vertices, run.indices)
            add(mesh)
            glyphRunCount += 1
            chunkStart = chunkEnd
        }
    }

    runOffscreenCommands { commandBuffer ->
        offscreen.prepareForColorAttachment(commandBuffer)
        val clearPass = imagePassExecutor.ensureOffscreenClearRenderPass(swapchainManager.imageFormat)
        VulkanCommands.vkCmdBeginRenderPassColor(
            commandBuffer,
            clearPass,
            offscreen.colorFramebuffer(clearPass),
            offscreen.width,
            offscreen.height,
            clearColor.r,
            clearColor.g,
            clearColor.b,
            clearColor.a,
        )
        VulkanCommands.vkCmdSetViewportRect(commandBuffer, 0f, 0f, offscreen.width.toFloat(), offscreen.height.toFloat(), 0f, 1f)
        VulkanCommands.vkCmdSetScissorRect(commandBuffer, 0, 0, offscreen.width, offscreen.height)
        glyphPipeline.bind(commandBuffer)
        glyphPipeline.bindFontAtlas(commandBuffer, font, atlas)
        glyphRunMeshes.forEach { mesh ->
            mesh.bind(frameIndex, commandBuffer)
            mesh.draw(frameIndex, commandBuffer, statsCounter)
        }
        Vulkan.vkCmdEndRenderPass(commandBuffer)
        offscreen.transitionToShaderReadOnly(commandBuffer)
    }
}

/** Vulkan's mesh allocation for [uploadUiRuns]. Meshes are per-frame-in-flight, so the frame slot
 * is captured once per staging pass rather than read per run. Each write a mesh actually makes is
 * counted into the frame's [UiUploadStats]. */
private class VulkanUiMeshUploader(
    private val renderer: Renderer,
    private val slots: UiMeshSlots,
    private val frameIndex: Int,
) : UiMeshUploader<DynamicMesh> {
    private fun DynamicMesh.write(vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh = apply {
        val before = uploadCount
        update(frameIndex, vertices, indices, forceUpload)
        if (uploadCount != before) renderer.statsCounter.recordUiUpload(vertices.size, indices.size)
    }

    override fun quadMesh(runIndex: Int, vertices: FloatArray, indices: IntArray): DynamicMesh =
        quadMesh(runIndex, vertices, indices, forceUpload = false)

    override fun roundedQuadMesh(runIndex: Int, vertices: FloatArray, indices: IntArray): DynamicMesh =
        roundedQuadMesh(runIndex, vertices, indices, forceUpload = false)

    override fun glyphMesh(runIndex: Int, vertices: FloatArray, indices: IntArray): DynamicMesh =
        glyphMesh(runIndex, vertices, indices, forceUpload = false)

    override fun decoratedGlyphMesh(runIndex: Int, vertices: FloatArray, indices: IntArray): DynamicMesh =
        decoratedGlyphMesh(runIndex, vertices, indices, forceUpload = false)

    override fun quadMesh(runIndex: Int, vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh =
        slots.quadMesh(runIndex).write(vertices, indices, forceUpload)

    override fun roundedQuadMesh(runIndex: Int, vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh =
        slots.roundedQuadMesh(runIndex).write(vertices, indices, forceUpload)

    override fun glyphMesh(runIndex: Int, vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh =
        slots.glyphMesh(runIndex).write(vertices, indices, forceUpload)

    override fun decoratedGlyphMesh(runIndex: Int, vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh =
        slots.glyphMesh(runIndex, decorated = true).write(vertices, indices, forceUpload)
}
