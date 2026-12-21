/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.renderer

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
import com.awakekt.awake.webgpu.pipeline.WebGpuImagePassParentTarget
import com.awakekt.awake.webgpu.pipeline.WebGpuUiRunRecorder
import com.awakekt.awake.webgpu.pipeline.bindGroup
import com.awakekt.awake.webgpu.texture.OffscreenRenderTarget
import com.awakekt.awake.webgpu.ui.DynamicMesh
import io.ygdrasil.webgpu.GPULoadOp
import io.ygdrasil.webgpu.GPUStoreOp
import io.ygdrasil.webgpu.RenderPassColorAttachment
import io.ygdrasil.webgpu.RenderPassDescriptor
import io.ygdrasil.webgpu.beginRenderPass

/**
 * UI primitive staging for the WebGPU backend. [font] samples the glyphs that carry no font of
 * their own; the glyph pipeline uploads each font's atlas the first time it binds it.
 */
internal fun Renderer.performDrawUi(
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
    target: RenderTarget? = null,
) {
    if (graphicsDevice.isDeviceLost) {
        uiRuns = emptyList()
        return
    }
    ensureUiQuadPipeline()
    uiRuns = uploadUiRuns(
        UiRunCoalescer.coalesce(
            primitives = primitives,
            maxQuadsPerRun = Renderer.MAX_UI_QUADS,
            retained = uiRunCache,
            imagePasses = imagePasses,
            snapshotSupported = true,
            targetContext = imagePassTargetContext(target),
            // Only the once-per-frame swapchain overlay (no target) reuses the pooled arrays; an
            // offscreen pass stages fresh so it never ping-pongs the overlay's buffers out of step.
            pool = if (target == null) uiRunArrayPool else null,
        ),
        WebGpuUiMeshUploader(this, bufferPools.uiSlotsFor(target)),
        defaultFont = font,
    )
    ensureUiRunPipelines()
}

/** Lazily ensures only the UI pipelines referenced by this frame's coalesced [Renderer.uiRuns]. */
private fun Renderer.ensureUiRunPipelines() {
    var ensuredGlyph = false
    var ensuredDecoratedGlyph = false
    var ensuredRoundedQuad = false
    for (index in uiRuns.indices) {
        when (val run = uiRuns[index]) {
            is DrawRun.GlyphRun -> {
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

/** Executes the shared, paint-order-preserving UI pass against an offscreen attachment. */
@Suppress("LongMethod")
internal fun Renderer.performDrawUiToTexture(
    target: RenderTarget,
    primitives: List<UiDrawPrimitive>,
    font: UiFont?,
    imagePasses: List<ImagePassPlacement> = emptyList(),
) {
    if (graphicsDevice.isDeviceLost) return
    val offscreen = target as OffscreenRenderTarget
    performDrawUi(primitives, font, imagePasses, target = offscreen)
    val quad = requireNotNull(uiRenderPipeline)
    quad.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    uiGlyphRenderPipeline?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    uiDecoratedGlyphRenderPipeline?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    uiTextureRenderPipelines.values.forEach {
        it.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    }
    uiRoundedQuadRenderPipeline?.writeScreenSize(offscreen.width.toFloat(), offscreen.height.toFloat())
    imagePassExecutor.beginPass()
    val encoder = createRenderEncoder()
    statsCounter.recordPass()
    var activePass = encoder.beginRenderPass(
        RenderPassDescriptor(
            colorAttachments = listOf(
                RenderPassColorAttachment(
                    view = offscreen.colorView,
                    loadOp = GPULoadOp.Clear,
                    // A graphics layer is composited over its parent. Clearing it with the
                    // scene colour would turn every uncovered pixel into an opaque rectangle.
                    clearValue = io.ygdrasil.webgpu.Color(0.0, 0.0, 0.0, 0.0),
                    storeOp = GPUStoreOp.Store,
                ),
            ),
        ),
    )
    val parentTarget = WebGpuImagePassParentTarget(
        colorTexture = offscreen.colorTexture,
        colorView = offscreen.colorView,
        colorFormat = offscreen.colorFormat,
        width = offscreen.width,
        height = offscreen.height,
        isOffscreen = true,
        sampleable = true,
    )
    SharedUiRenderFeature().recordCommands(
        runs = uiRuns,
        surfaceWidth = offscreen.width,
        surfaceHeight = offscreen.height,
        recorder = WebGpuUiRunRecorder(
            encoder = activePass,
            quad = quad,
            roundedQuad = uiRoundedQuadRenderPipeline,
            glyph = uiGlyphRenderPipeline,
            decoratedGlyph = uiDecoratedGlyphRenderPipeline,
            textures = uiTextureRenderPipelines,
            textureMeshForPrimitive = ::textureMeshForPrimitive,
            executeImagePass = { chain ->
                activePass = imagePassExecutor.executeImagePass(
                    commandEncoder = encoder,
                    currentPassEncoder = activePass,
                    parentTarget = parentTarget,
                    chain = chain,
                    stats = statsCounter,
                )
                activePass
            },
            stats = statsCounter,
        ),
    )
    activePass.end()
    submitRenderCommands(encoder)
}

/** Runs one sampled full-target composite; source and destination are never attached here. */
internal fun Renderer.performCompositeUiTargets(
    destination: RenderTarget,
    source: RenderTarget,
    output: RenderTarget,
    mode: UiTargetCompositeMode,
) {
    if (graphicsDevice.isDeviceLost) return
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
    val pipeline = uiTargetCompositePipelines.getOrPut(mode) {
        com.awakekt.awake.webgpu.ui.UiTargetCompositePipeline(
            graphicsDevice,
            swapchainManager,
            uiTargetCompositeShaderCode,
            mode,
        )
    }
    val encoder = createRenderEncoder()
    statsCounter.recordPass()
    encoder.beginRenderPass(
        RenderPassDescriptor(
            colorAttachments = listOf(
                RenderPassColorAttachment(
                    view = outputTarget.colorView,
                    loadOp = GPULoadOp.Clear,
                    clearValue = io.ygdrasil.webgpu.Color(0.0, 0.0, 0.0, 0.0),
                    storeOp = GPUStoreOp.Store,
                ),
            ),
        ),
    ) {
        setPipeline(pipeline.pipeline)
        bindGroup(0u, pipeline.bindGroupFor(sourceTarget, destinationTarget))
        draw(3u)
        statsCounter.recordDraw(3)
        end()
    }
    submitRenderCommands(encoder)
}

/** WebGPU's mesh allocation for [uploadUiRuns], into the pass's own [slots]. Single-buffered, so no
 * frame index. Each write a mesh actually makes is counted into the frame's [UiUploadStats]. */
private class WebGpuUiMeshUploader(private val renderer: Renderer, private val slots: UiMeshSlots) : UiMeshUploader<DynamicMesh> {
    private fun DynamicMesh.write(vertices: FloatArray, indices: IntArray, forceUpload: Boolean): DynamicMesh = apply {
        val floats = uploadedFloats
        val ints = uploadedInts
        update(vertices, indices, forceUpload)
        if (uploadedFloats + uploadedInts != floats + ints) {
            renderer.statsCounter.recordUiUpload((uploadedFloats - floats).toInt(), (uploadedInts - ints).toInt())
        }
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
