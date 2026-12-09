/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.pipeline

import com.awakekt.awake.core.graphics2d.TextureCompositeMode
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.passes2d.TexturedPrimitiveRun
import com.awakekt.awake.render.passes2d.UiPipelineKind
import com.awakekt.awake.render.passes2d.UiRunRecorder
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.webgpu.material.Material
import com.awakekt.awake.webgpu.ui.DynamicMesh
import com.awakekt.awake.webgpu.ui.UiRenderPipeline
import io.ygdrasil.webgpu.GPURenderPassEncoder

/**
 * WebGPU's half of [com.awakekt.awake.render.passes2d.SharedUiRenderFeature] -- the
 * mirror of Vulkan's `VulkanUiRunRecorder`. Built per UI pass, around the encoder whose render
 * pass the caller has already begun.
 *
 * [textureMeshForPrimitive] is a pool, not one shared mesh: `queue.writeBuffer` is queue-
 * scheduled rather than interleaved with encoding, so a run's later primitive writing a shared
 * mesh would land before an earlier, already-encoded draw reads it.
 */
@Suppress("LongParameterList")
internal class WebGpuUiRunRecorder(
    private var encoder: GPURenderPassEncoder,
    private val quad: UiRenderPipeline,
    private val roundedQuad: UiRenderPipeline?,
    private val glyph: UiRenderPipeline?,
    private val decoratedGlyph: UiRenderPipeline? = null,
    private val textures: Map<TextureCompositeMode, UiRenderPipeline>,
    private val textureMeshForPrimitive: (Int) -> DynamicMesh,
    private val executeImagePass: (ImagePassChain) -> GPURenderPassEncoder = { encoder },
    private val stats: RenderStatsCounter,
) : UiRunRecorder<DynamicMesh> {

    private var boundPipeline: UiRenderPipeline? = null

    /** Count of `encoder.setPipeline` calls issued by this recorder, for unit tests. */
    internal var pipelineBinds: Int = 0
        private set

    override fun bindPipeline(kind: UiPipelineKind): Boolean {
        val pipeline = when (kind) {
            UiPipelineKind.Quad -> quad
            UiPipelineKind.RoundedQuad -> roundedQuad
            UiPipelineKind.Glyph -> glyph
            UiPipelineKind.DecoratedGlyph -> decoratedGlyph
            // A texture chooses its exact blend/alpha-convention pipeline in
            // drawTexturePrimitive. Requiring the straight-alpha default here would discard a
            // run that contains only premultiplied render-target textures.
            UiPipelineKind.Texture -> if (textures.isEmpty()) null else quad
        }
        // Texture binds nothing up front: each primitive binds its own material bind group.
        if (pipeline != null && kind != UiPipelineKind.Texture && boundPipeline !== pipeline) {
            encoder.setPipeline(pipeline.pipeline)
            pipelineBinds += 1
            // Glyph's group 0 is its font's -- atlas and uniforms -- bound in bindGlyphFont.
            if (!kind.isGlyph) encoder.bindGroup(0u, pipeline.screenSizeBindGroup)
            boundPipeline = pipeline
        }
        if (kind.isGlyph) boundGlyph = pipeline
        return pipeline != null
    }

    /** The glyph pipeline [bindPipeline] last bound, plain or decorated, which [bindGlyphFont] binds a font into. */
    private var boundGlyph: UiRenderPipeline? = null

    override fun bindGlyphFont(font: UiFont): Boolean {
        val pipeline = boundGlyph ?: return false
        encoder.bindGroup(0u, pipeline.fontBindGroup(font))
        return true
    }

    override fun drawMesh(mesh: DynamicMesh) {
        encoder.setVertexBuffer(0u, mesh.vertexBufferRef())
        encoder.setIndexBuffer(mesh.indexBufferRef(), DynamicMesh.indexFormat)
        encoder.drawIndexed(mesh.drawIndexCount.toUInt())
        stats.recordDraw(mesh.drawIndexCount)
    }

    override fun setScissor(x: Int, y: Int, width: Int, height: Int) {
        encoder.setScissorRect(x.toUInt(), y.toUInt(), width.toUInt(), height.toUInt())
    }

    override fun drawTexturePrimitive(primitive: TexturedPrimitiveRun, slotIndex: Int) {
        val pipeline = textures[primitive.compositeMode] ?: return
        val material = primitive.texture as Material
        // Its owner destroyed it after this UI was staged, so it is no longer on screen to draw.
        if (!material.isSampleable) return
        val mesh = textureMeshForPrimitive(slotIndex)
        if (boundPipeline !== pipeline) {
            encoder.setPipeline(pipeline.pipeline)
            pipelineBinds += 1
            boundPipeline = pipeline
        }
        encoder.bindGroup(0u, pipeline.bindGroupFor(material))
        mesh.update(primitive.vertices, primitive.indices, primitive.requiresUpload)
        drawMesh(mesh)
    }

    override fun executeImagePass(chain: ImagePassChain, hasMoreImagePasses: Boolean) {
        boundPipeline = null
        encoder = executeImagePass.invoke(chain)
    }
}
