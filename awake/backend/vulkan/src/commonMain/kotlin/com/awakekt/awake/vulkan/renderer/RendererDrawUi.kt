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
import com.awakekt.awake.render.passes2d.UiMeshUploader
import com.awakekt.awake.render.passes2d.UiRunCoalescer
import com.awakekt.awake.render.passes2d.uploadUiRuns
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.material.Material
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
    ensureUiRunResources(ensurePipelines = ensurePipelines)
}

/**
 * Uploads font atlases for every glyph run and lazily builds only the UI pipelines actually
 * referenced by this frame's already-coalesced [Renderer.uiRuns], allocating nothing.
 */
private fun Renderer.ensureUiRunResources(ensurePipelines: Boolean) {
    if (!ensurePipelines) {
        for (index in uiRuns.indices) {
            val run = uiRuns[index]
            if (run is DrawRun.GlyphRun) ensureFontAtlas(run.font)
        }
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
                    ensureGlyphPipeline()
                    ensuredGlyph = true
                }
                if (run.decorated && !ensuredDecoratedGlyph) {
                    ensureDecoratedGlyphPipeline()
                    ensuredDecoratedGlyph = true
                }
            }
            is DrawRun.TextureRun -> {
                val runPrimitives = run.primitives
                for (primitiveIndex in runPrimitives.indices) {
                    ensureTextureQuadPipeline(runPrimitives[primitiveIndex].compositeMode)
                }
            }
            is DrawRun.RoundedQuadRun -> if (!ensuredRoundedQuad) {
                ensureRoundedQuadPipeline()
                ensuredRoundedQuad = true
            }
            is DrawRun.QuadRun,
            is DrawRun.ClipRun,
            is DrawRun.ImagePassRun,
            -> Unit
        }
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
    flushPendingOffscreenUiPassesIfReferencing(imageViewHandle, material)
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
 * Headless/offscreen test hook: renders a full frame's worth of [UiDrawPrimitive]s into [target]
 * synchronously, through the same shared, paint-order-preserving UI pass the swapchain uses.
 */
fun Renderer.renderUiToTexture(
    target: RenderTarget,
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
) {
    enqueueDrawUiToTexture(target, primitives, font, imagePasses)
    flushPendingOffscreenUiPassesSynchronously()
}

/** Samples [source] and [destination] into [output] without ever attaching a sampled target. */
internal fun Renderer.performCompositeUiTargets(
    destination: RenderTarget,
    source: RenderTarget,
    output: RenderTarget,
    mode: UiTargetCompositeMode,
) {
    enqueueCompositeUiTargets(destination, source, output, mode)
    flushPendingOffscreenUiPassesSynchronously()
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
internal class VulkanUiMeshUploader(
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
