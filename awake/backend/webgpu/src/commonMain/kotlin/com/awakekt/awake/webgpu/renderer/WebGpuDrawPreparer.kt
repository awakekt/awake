/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.renderer

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.render.command.GpuDrawPreparationContext
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuDrawRequest
import com.awakekt.awake.render.command.GpuResolvedDraw
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.passes.FrameUniformInputs
import com.awakekt.awake.render.passes.ResolvedDrawCache
import com.awakekt.awake.render.passes.drawsEdges
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.InstancedDrawKind
import com.awakekt.awake.render.pipeline.canInstance
import com.awakekt.awake.render.pipeline.canInstanceSkinned
import com.awakekt.awake.render.pipeline.depthRenderKey
import com.awakekt.awake.render.pipeline.edges
import com.awakekt.awake.render.pipeline.resolveInstanced
import com.awakekt.awake.webgpu.material.Material
import com.awakekt.awake.webgpu.material.dropDrawGroups
import com.awakekt.awake.webgpu.pipeline.DepthOnlyPipeline
import com.awakekt.awake.webgpu.pipeline.DepthPrePassFeature
import com.awakekt.awake.webgpu.pipeline.RenderPipeline
import com.awakekt.awake.webgpu.pipeline.WebGpuBindGroupHandle
import com.awakekt.awake.webgpu.pipeline.WebGpuPipelineHandle

/** Prepares one generic draw through WebGPU's existing resource preparation code. */
internal class WebGpuDrawPreparer(
    private val renderer: Renderer,
) : GpuDrawPreparer {
    /** Each single draw's uniform slot and each instanced draw's slot and instance buffers, by what
     * the draw is: a draw culled earlier in the list leaves every later one where it was. */
    private val singleSlots = StableDrawSlots(onRelease = renderer::dropMaterialGroups)
    private val instancedSlots = StableDrawSlots(onRelease = renderer::dropMaterialGroups)

    /** Edge draws so far this batch, numbering their uniform slots in the edge pipelines' pools
     * from 0 rather than after every visible draw. */
    private var edgeRuns = 0

    /** The frame's share of the uniform blocks, so a draw whose block would come out the same is not packed again. */
    private val frameInputs = FrameUniformInputs()
    private var frameVersion = NO_FRAME_VERSION

    /** Each slot's last packet, handed back while its draw resolves the same (#1555, #1742). */
    internal val resolvedDraws = ResolvedDrawCache(::sameWebGpuBinding)

    /** Instanced casters' stable shared depth groups (#1621). */
    internal val sharedDepth = SharedDepthBindings(renderer.graphicsDevice.wgpuContext.device, renderer.uniformUploads)

    /** Whether this batch's wireframe-overlay edges have their frame block staged yet. */
    private var edgeFrameStaged = false

    override fun canInstance(format: VertexFormat): Boolean = format in renderer.instancedPipelines

    override fun canInstance(format: VertexFormat, cullMode: CullMode): Boolean = renderer.pipelines.canInstance(format, cullMode)

    override fun canInstanceSkinned(format: VertexFormat, cullMode: CullMode): Boolean =
        renderer.pipelines.canInstanceSkinned(format, cullMode)

    override fun canTintInstances(format: VertexFormat, cullMode: CullMode): Boolean =
        renderer.pipelines.resolveInstanced(format, InstancedDrawKind.Plain, cullMode = cullMode)?.readsInstanceTint == true

    /** The shadow depth pipelines set `unclippedDepth` exactly when the device can honour it. */
    override val clampsShadowDepth: Boolean get() = renderer.graphicsDevice.unclippedDepth

    /** Queue writes are ordered with submissions, so a resolved frame's buffers hold until rewritten. */
    override val redrawsPreparedFrames: Boolean get() = true

    override fun prepare(
        request: GpuDrawRequest,
        sourceIndex: Int,
        context: GpuDrawPreparationContext,
    ): GpuResolvedDraw? {
        if (sourceIndex == 0) startBatch(context)
        val edgePipeline = if (context.edges) edgePipelineFor(request) ?: return null else null
        if (edgePipeline != null) stageEdgeFrame(context)
        val primary = primaryBinding()
        val instanced = request.instanceModels != null
        val singleIndex = when {
            edgePipeline != null -> edgeRuns++
            instanced -> sourceIndex
            else -> singleSlots.slotFor(request.mesh, request.material)
        }
        val instancedIndex = if (instanced) instancedSlots.slotFor(request.mesh, request.material) else sourceIndex
        val kind = ResolvedDrawCache.kindOf(edges = edgePipeline != null, instanced = instanced)
        val slot = if (instanced && edgePipeline == null) instancedIndex else singleIndex
        val draw = renderer.prepareGpuDraw(
            cmd = request,
            singleIndex = singleIndex,
            instancedIndex = instancedIndex,
            isTransparent = request.transparent,
            primary = primary,
            viewProjection = context.viewProjection,
            cameraEye = context.cameraEye,
            cameraForward = context.cameraForward,
            lightUniforms = context.passUniforms,
            shadowCascades = context.cascades(),
            fogColor = context.environment.fogColor,
            fogDensity = context.environment.fogDensity,
            debugView = context.environment.debugView,
            exposure = context.environment.exposure,
            edgePipeline = edgePipeline,
            frameVersion = frameVersion,
        ) ?: return null
        // An edge draws over the frame and casts nothing, so it has no depth pass to join.
        if (edgePipeline != null) return resolvedDraws.resolve(kind, slot, draw)
        // A renderer may request camera-space depth, or a mask, without requesting shadow cascades.
        // The resolved packet still needs a depth pipeline and material binding for that pass; one
        // group serves every depth pass, whose group-0 layouts are the same.
        val depthFeature = renderer.depthPrePass ?: renderer.sceneDepthPass ?: renderer.maskPass
        val format = draw.vertexFormat ?: return resolvedDraws.resolve(kind, slot, draw)
        val depthKey = request.depthRenderKey()
        val depthPipeline = depthFeature?.pipelineFor(depthKey, format)
        val sourceMaterial = request.material as? com.awakekt.awake.webgpu.material.Material
        // Keyed even when it casts nothing, so the depth pass leaves a masked draw out rather than
        // drawing its whole card. One copy either way, not one per step (#1555).
        // A masked caster casts through its texture, so it needs one.
        val canCast = request.alphaMode != AlphaMode.Masked || sourceMaterial?.hasTexture == true
        if (depthPipeline == null || sourceMaterial == null || !canCast) {
            return resolvedDraws.resolve(kind, slot, draw, depthKey)
        }
        val depthMaterial = depthMaterialBinding(request, draw, depthKey, depthFeature, depthPipeline, sourceMaterial)
        val depthPalette = if (depthKey.kind == DepthCasterKind.SkinnedInstanced) {
            draw.jointPaletteGpuBuffer?.let { depthFeature.paletteBinding(depthPipeline, it) }
        } else {
            null
        }
        return resolvedDraws.resolve(
            kind = kind,
            slot = slot,
            draw = draw,
            depthRenderKey = depthKey,
            alphaCutoff = request.alphaCutoff,
            depthPipeline = depthPipeline.handle,
            depthMaterialBinding = depthMaterial,
            depthJointPaletteBinding = depthPalette,
        )
    }

    /**
     * The group [draw]'s depth passes bind: a masked caster's through its material's textures, and
     * an opaque one's from its own uniform buffer, or the group an alike instanced caster already has.
     */
    @Suppress("LongParameterList")
    private fun depthMaterialBinding(
        request: GpuDrawRequest,
        draw: WebGpuPreparedDraw,
        depthKey: DepthRenderKey,
        depthFeature: DepthPrePassFeature,
        depthPipeline: DepthOnlyPipeline,
        sourceMaterial: Material,
    ): MaterialBinding? {
        val buffer = draw.uniformBuffer ?: return null
        val wholeBlock = draw.packsWholeBlock()
        return if (request.alphaMode == AlphaMode.Masked) {
            depthFeature.materialBinding(depthPipeline, sourceMaterial, buffer)
        } else {
            sharedDepth.bindingFor(request, depthKey, depthFeature, depthPipeline, draw.pipeline, wholeBlock) {
                depthFeature.materialBinding(depthPipeline, buffer, wholeBlock)
            }
        }
    }

    private var primary: PrimaryPipelineBinding? = null

    /** The primary pipeline as a draw binds it, made again only when the pipeline or wireframe changed. */
    private fun primaryBinding(): PrimaryPipelineBinding {
        val handle = renderer.renderPipeline.handle
        val wireframe = renderer.wireframe && renderer.wireframeRenderPipeline != null
        val cached = primary
        if (cached != null && cached.pipeline === handle && cached.wireframe == wireframe) return cached
        return PrimaryPipelineBinding(handle, wireframe).also { primary = it }
    }

    /** The batch's edges are a pass of their own: their view-projection and debug code, staged once. */
    private fun stageEdgeFrame(context: GpuDrawPreparationContext) {
        if (edgeFrameStaged) return
        renderer.graphicsDevice.frameUniforms.stage(renderer.uniformUploads, context, context.cascades(), edges = true)
        edgeFrameStaged = true
    }

    private fun startBatch(context: GpuDrawPreparationContext) {
        // A batch prepared and never drawn has its writes land now, so the stage holds one batch at most.
        renderer.flushUniformUploads()
        singleSlots.begin()
        instancedSlots.begin()
        edgeRuns = 0
        edgeFrameStaged = false
        sharedDepth.beginBatch()
        val environment = context.environment
        // Before any draw of the batch: the block its lit draws read beside their own.
        renderer.graphicsDevice.frameUniforms.stage(renderer.uniformUploads, context, context.cascades())
        renderer.graphicsDevice.frameUniforms.stageIdentity(renderer.uniformUploads)
        frameVersion = frameInputs.update(
            viewProjection = context.viewProjection,
            cameraEye = context.cameraEye,
            cameraForward = context.cameraForward,
            lightPayload = context.passUniforms,
            shadowCascades = context.cascades(),
            fogColor = environment.fogColor,
            fogDensity = environment.fogDensity,
            debugView = environment.debugView,
            exposure = environment.exposure,
        )
    }

    /** These shadow cascades, or the bare shadow matrices as cascades without splits. */
    private fun GpuDrawPreparationContext.cascades(): GpuShadowCascadeData? = shadowCascadeData ?: shadowViewProjections
        .takeIf { it.isNotEmpty() }
        ?.let { GpuShadowCascadeData(it, FloatArray(it.size) { Float.MAX_VALUE }) }

    /** The edge pipeline that draws [request]'s edges, or null when a wireframe overlay draws none. */
    private fun edgePipelineFor(request: GpuDrawRequest): RenderPipeline? =
        (request.material as? Material)
            ?.takeIf { request.drawsEdges(it.uniformFloatCount) }
            ?.let { renderer.pipelines.edges(request.mesh.format) }
}

/** A draw whose single block starts with its MVP, which reads the identity frame block in a camera-depth pass. */
private fun WebGpuPreparedDraw.packsWholeBlock(): Boolean = (pipeline as? WebGpuPipelineHandle)?.splitDrawBlockFloats == 0

/** The same binding: two wrappers a textured draw makes afresh each frame around one `GPUBindGroup`. */
private fun sameWebGpuBinding(a: MaterialBinding?, b: MaterialBinding?): Boolean =
    a is WebGpuBindGroupHandle && b is WebGpuBindGroupHandle && a.bindGroup === b.bindGroup

/** A slot given back drops the groups its material built for the slot's buffers, so none outlives its draw (#1621). */
private fun Renderer.dropMaterialGroups(material: Any, slot: Int) {
    val textured = material as? Material ?: return
    bufferPools.forEachUniformBufferAt(slot) { textured.dropDrawGroups(it) }
}
