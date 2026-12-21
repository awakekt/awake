/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.pipeline

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.command.GpuSubPass
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.passes.ContentDepthSource
import com.awakekt.awake.render.passes.resolvedDepthRenderKey
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.ShadowCascadePassBinding
import com.awakekt.awake.render.renderer.RenderPassKind
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.webgpu.pipeline.bundles.BundleLayout
import com.awakekt.awake.webgpu.pipeline.bundles.RetainedBundleStore
import com.awakekt.awake.webgpu.texture.DepthTarget
import io.ygdrasil.webgpu.GPUCommandEncoder
import io.ygdrasil.webgpu.GPULoadOp
import io.ygdrasil.webgpu.GPUStoreOp
import io.ygdrasil.webgpu.RenderPassDepthStencilAttachment
import io.ygdrasil.webgpu.RenderPassDescriptor
import io.ygdrasil.webgpu.beginRenderPass

/**
 * Renders the frame's draws a second time, depth only, into [depthTarget], before the scene
 * pass. Knows nothing about why a caller wants that depth: the transform is whatever the
 * caller's own vertex shader reads out of the per-draw uniform buffer.
 *
 * Content features add draws of their own through `contentCasters`, as on Vulkan.
 */
class DepthPrePassFeature internal constructor(
    val depthTarget: DepthTarget,
    private val depthOnlyPipeline: DepthOnlyPipeline,
    private val variantPipelines: Map<DepthCasterKind, DepthOnlyPipeline> = emptyMap(),
    private val formatPipelines: Map<VertexFormat, DepthOnlyPipeline> = emptyMap(),
    private val keyedVariantPipelines: Map<DepthRenderKey, DepthOnlyPipeline> = emptyMap(),
    private val instancedFormatPipelines: Map<VertexFormat, DepthOnlyPipeline> = emptyMap(),
    private val ownedCascadeBuffers: CascadeUniformBuffers?,
) {
    constructor(
        depthTarget: DepthTarget,
        depthOnlyPipeline: DepthOnlyPipeline,
        variantPipelines: Map<DepthCasterKind, DepthOnlyPipeline> = emptyMap(),
        formatPipelines: Map<VertexFormat, DepthOnlyPipeline> = emptyMap(),
        keyedVariantPipelines: Map<DepthRenderKey, DepthOnlyPipeline> = emptyMap(),
        instancedFormatPipelines: Map<VertexFormat, DepthOnlyPipeline> = emptyMap(),
    ) : this(
        depthTarget = depthTarget,
        depthOnlyPipeline = depthOnlyPipeline,
        variantPipelines = variantPipelines,
        formatPipelines = formatPipelines,
        keyedVariantPipelines = keyedVariantPipelines,
        instancedFormatPipelines = instancedFormatPipelines,
        ownedCascadeBuffers = null,
    )

    /** The owning `Renderer`'s counter, set when it takes this feature: a pass is built first. */
    internal var stats: RenderStatsCounter? = null

    /** Where each cascade keeps its casters as render bundles; null records them directly. */
    internal var retainedBundles: RetainedBundleStore? = null

    /** Whether each pass this records counts as a shadow pass: true for the light's cascades, not the camera's depth. */
    internal var countsShadowPasses = false

    /** Total depth render passes recorded over this feature's lifetime, for pass-count regression tests. */
    internal var passesRecorded: Long = 0L
        private set

    /** Draws that bound `PreparedDraw.depthPipeline` directly without recomputing a key or map lookup, for tests. */
    internal var preResolvedPipelineHits: Long = 0L

    /** Shared cascade uniform buffers owned by this feature, reused by dynamically attached content casters. */
    internal val sharedCascadeBuffers: CascadeUniformBuffers? get() = ownedCascadeBuffers

    /** What a cascade's retained bundle declares: no colour, [depthTarget]'s own depth format. */
    private val cascadeLayout = BundleLayout(emptyList(), depthTarget.textureFormat, sampleCount = 1)

    /** A content feature's depth pipeline, over that feature's own group 0, and what hands it a
     * draw each frame. Its pipeline is the caller's to destroy, once removed from `contentCasters`. */
    internal class ContentCaster(val pipeline: DepthOnlyPipeline, val source: ContentDepthSource)

    /** Drawn in every rendered sub-pass, after the frame's draws. */
    internal val contentCasters = ArrayList<ContentCaster>()

    private val baseCascadePipelines: List<DepthOnlyPipeline> = buildList {
        add(depthOnlyPipeline)
        addAll(variantPipelines.values)
        addAll(keyedVariantPipelines.values)
        addAll(formatPipelines.values)
        addAll(instancedFormatPipelines.values)
    }.distinct()
    internal var initializedLayers = BooleanArray(depthTarget.layers)
    internal var dirtyLayers = BooleanArray(depthTarget.layers)
    private val casterRangeStarts = IntArray(MAX_CONTENT_DEPTH_RANGES)
    private val casterRangeCounts = IntArray(MAX_CONTENT_DEPTH_RANGES)

    /** Total `writeBufferFloats` cascade uploads across this pass's distinct cascade buffer sets, for tests. */
    internal val cascadeWrites: Long
        get() = buildList {
            ownedCascadeBuffers?.let(::add)
            for (i in baseCascadePipelines.indices) baseCascadePipelines[i].cascadeUniforms?.let(::add)
            for (i in contentCasters.indices) contentCasters[i].pipeline.cascadeUniforms?.let(::add)
        }.distinct().sumOf { it.writes }

    init {
        for (i in baseCascadePipelines.indices) {
            baseCascadePipelines[i].ownerFeature = this
        }
    }

    /** Casters' depth groups built by this pass's pipelines, over its life: for tests (#1621). */
    internal val depthGroupsCreated: Long
        get() = buildList {
            addAll(baseCascadePipelines)
            for (i in contentCasters.indices) add(contentCasters[i].pipeline)
        }.distinct().sumOf { it.groupsCreated }

    /** This pass own pipeline, for a caller that has to build the prepared draws it takes. */
    val depthOnlyHandle get() = depthOnlyPipeline.handle

    internal fun pipelineFor(kind: DepthCasterKind, format: VertexFormat): DepthOnlyPipeline? {
        val pipeline = when (kind) {
            DepthCasterKind.Ordinary -> formatPipelines[format] ?: depthOnlyPipeline
            DepthCasterKind.Instanced ->
                instancedFormatPipelines[format]?.takeUnless { format.isSkinned } ?: variantPipelines[kind]
            // A skinned pipeline's own depth shader first; the plan's variant covers the plain format.
            DepthCasterKind.Skinned -> formatPipelines[format] ?: variantPipelines[kind]
            DepthCasterKind.SkinnedInstanced ->
                instancedFormatPipelines[format]?.takeIf { format.isSkinned } ?: variantPipelines[kind]
            else -> variantPipelines[kind]
        }
        return pipeline?.takeIf { it.vertexFormat == format }
    }

    internal fun pipelineFor(key: DepthRenderKey, format: VertexFormat): DepthOnlyPipeline? {
        // A masked caster cannot use an opaque fallback: that would write depth for discarded
        // texels and make later passes treat transparent holes as solid geometry. Until the
        // backend has a keyed masked resource, omit this draw from the depth pass safely.
        if (key.alphaMode == AlphaMode.Masked) {
            return keyedVariantPipelines[key]?.takeIf { it.vertexFormat == format }
        }
        return (keyedVariantPipelines[key] ?: pipelineFor(key.kind, format))
            ?.takeIf { it.vertexFormat == format }
    }

    internal fun materialBinding(pipeline: DepthOnlyPipeline, buffer: io.ygdrasil.webgpu.GPUBuffer, wholeBlock: Boolean = false) =
        pipeline.materialBinding(buffer, wholeBlock)

    internal fun materialBinding(
        pipeline: DepthOnlyPipeline,
        material: com.awakekt.awake.webgpu.material.Material,
        uniformBuffer: io.ygdrasil.webgpu.GPUBuffer,
    ) = pipeline.materialBinding(material, uniformBuffer)

    internal fun paletteBinding(pipeline: DepthOnlyPipeline, buffer: io.ygdrasil.webgpu.GPUBuffer) =
        pipeline.paletteBinding(buffer)

    /**
     * One render pass per cascade, each into that cascade's own layer.
     *
     * A pass per layer rather than one pass over the array, for the reason Vulkan's twin gives:
     * an attachment is a single layer, and writing several at once is multiview -- a different
     * feature with its own support question on both backends.
     */
    fun recordCommands(
        encoder: GPUCommandEncoder,
        draws: List<PreparedDraw>,
        cascades: GpuShadowCascadeData,
        environment: GpuEnvironmentState? = null,
        cameraEye: Vec3f? = null,
    ) = recordCommands(encoder, draws, cascades.viewProjections, environment, cameraEye)

    /** Records the generic packet's arbitrary layered depth resource. */
    fun recordCommands(
        encoder: GPUCommandEncoder,
        draws: List<PreparedDraw>,
        viewProjections: List<Mat4>,
        environment: GpuEnvironmentState? = null,
        cameraEye: Vec3f? = null,
    ) {
        require(viewProjections.isNotEmpty()) { "A layered depth pass needs at least one matrix." }
        if (dirtyLayers.size != depthTarget.layers) {
            initializedLayers = BooleanArray(depthTarget.layers)
            dirtyLayers = BooleanArray(depthTarget.layers)
        }
        val activeCount = minOf(viewProjections.size, depthTarget.layers)
        for (cascade in 0 until activeCount) {
            if (countsShadowPasses) stats?.beginShadowPass()
            recordCascade(encoder, draws, cascade, viewProjections[cascade], environment, cameraEye = cameraEye)
            stats?.countAs(RenderPassKind.Other)
            initializedLayers[cascade] = true
            dirtyLayers[cascade] = true
        }
        for (layer in activeCount until minOf(4, depthTarget.layers)) {
            if (!initializedLayers[layer] || dirtyLayers[layer]) {
                recordCascade(encoder, emptyList(), layer, cascadeViewProjection = null)
                initializedLayers[layer] = true
                dirtyLayers[layer] = false
            }
        }
    }

    /**
     * Records only the requested subpasses, avoiding redundant passes over unused layers. Each one
     * also draws the content casters that [environment] lets draw. [view] is the view these
     * cascades shadow (its target): each view keeps its own cascades' bundles (#1621).
     */
    fun recordCommands(
        encoder: GPUCommandEncoder,
        subPasses: List<GpuSubPass>,
        environment: GpuEnvironmentState,
        view: Any? = null,
        cameraEye: Vec3f? = null,
    ) {
        if (subPasses.isEmpty()) return
        if (dirtyLayers.size != depthTarget.layers) {
            initializedLayers = BooleanArray(depthTarget.layers)
            dirtyLayers = BooleanArray(depthTarget.layers)
        }
        var activeLayersMask = 0L
        for (i in subPasses.indices) {
            val subPass = subPasses[i]
            val layer = subPass.targetLayer
            if (layer in 0 until depthTarget.layers) {
                if (layer < Long.SIZE_BITS) activeLayersMask = activeLayersMask or (1L shl layer)
                if (countsShadowPasses) stats?.beginShadowPass()
                recordCascade(encoder, subPass.resolvedDraws, layer, subPass.viewProjection, environment, view, cameraEye)
                stats?.countAs(RenderPassKind.Other)
                initializedLayers[layer] = true
                dirtyLayers[layer] = true
            }
        }
        val clearLimit = minOf(4, depthTarget.layers)
        for (cascade in 0 until clearLimit) {
            val renderedThisFrame = (activeLayersMask and (1L shl cascade)) != 0L
            if (!renderedThisFrame && (!initializedLayers[cascade] || dirtyLayers[cascade])) {
                recordCascade(encoder, emptyList(), cascade, cascadeViewProjection = null, view = view)
                initializedLayers[cascade] = true
                dirtyLayers[cascade] = false
            }
        }
    }

    /**
     * Clears layers to the far plane with an empty pass each. When [onlyDirty] is true, skips
     * already-initialized clean layers so idle unmasked frames pay zero render passes.
     */
    fun clearLayers(encoder: GPUCommandEncoder, onlyDirty: Boolean = false) {
        val resized = dirtyLayers.size != depthTarget.layers
        if (resized) {
            initializedLayers = BooleanArray(depthTarget.layers)
            dirtyLayers = BooleanArray(depthTarget.layers)
        }
        val forceAll = !onlyDirty || resized
        for (layer in 0 until depthTarget.layers) {
            if (forceAll || !initializedLayers[layer] || dirtyLayers[layer]) {
                recordCascade(encoder, emptyList(), layer, cascadeViewProjection = null)
                initializedLayers[layer] = true
                dirtyLayers[layer] = false
            }
        }
    }

    @Suppress("LongParameterList")
    private fun recordCascade(
        encoder: GPUCommandEncoder,
        draws: List<PreparedDraw>,
        cascade: Int,
        cascadeViewProjection: Mat4?,
        content: GpuEnvironmentState? = null,
        view: Any? = null,
        cameraEye: Vec3f? = null,
    ) {
        passesRecorded += 1L
        stats?.recordPass()
        encoder.beginRenderPass(
            RenderPassDescriptor(
                colorAttachments = emptyList(),
                depthStencilAttachment = RenderPassDepthStencilAttachment(
                    view = depthTarget.viewFor(cascade),
                    depthClearValue = 1.0f,
                    depthLoadOp = GPULoadOp.Clear,
                    depthStoreOp = GPUStoreOp.Store,
                ),
            ),
        ) {
            // Every view's cascades draw into the one shadow map: kept by its layer alone, two views
            // a frame (a canvas view's portrait beside the main one) replaced each other's cells,
            // and every cascade cell was encoded again every frame (#1621).
            val key: Any = if (view == null) depthTarget.viewFor(cascade) else ViewCascade(view, cascade)
            val retained = retainedBundles?.pass(key, cascadeLayout)
            val recorder = WebGpuCommandRecorder(this, stats, retained)
            recorder.setScissor(0, 0, depthTarget.width, depthTarget.height)
            var boundPipeline: DepthOnlyPipeline? = null
            var drawIndex = 0
            recorder.beginRetained(CASTERS)
            while (drawIndex < draws.size) {
                boundPipeline = recordCascadeDraw(recorder, draws[drawIndex], cascade, cascadeViewProjection, boundPipeline)
                drawIndex += 1
            }
            recorder.endRetained()
            if (content != null) {
                recorder.recordContentCasters(
                    contentCasters,
                    cascade,
                    cascadeViewProjection,
                    content,
                    cameraEye,
                    countsShadowPasses,
                    casterRangeStarts,
                    casterRangeCounts,
                )
            }
            end()
        }
    }

    /**
     * Destroys every depth-only pipeline this feature built, each exactly once, and then its depth
     * target. Call once, after the last frame that renders or samples the depth.
     */
    fun destroy() {
        for (i in baseCascadePipelines.indices) {
            baseCascadePipelines[i].destroy()
        }
        ownedCascadeBuffers?.destroy()
        depthTarget.destroy()
    }
}

/**
 * Resolves the depth pipeline for [prepared], taking its pre-resolved [PreparedDraw.depthPipeline]
 * directly when it belongs to this feature (0 map lookups) and otherwise resolving against this
 * feature's own pipelines (e.g. camera scene-depth/mask passes or hand-built test draws).
 */
private fun DepthPrePassFeature.resolvePipelineForDraw(prepared: PreparedDraw): DepthOnlyPipeline? {
    val preResolved = (prepared.depthPipeline as? WebGpuPipelineHandle)?.depthOwner
    return if (preResolved != null && preResolved.ownerFeature === this) {
        preResolvedPipelineHits += 1L
        preResolved
    } else {
        prepared.vertexFormat?.let { format ->
            pipelineFor(prepared.resolvedDepthRenderKey(), format)
        }
    }
}

private fun DepthPrePassFeature.recordCascadeDraw(
    recorder: WebGpuCommandRecorder,
    prepared: PreparedDraw,
    cascade: Int,
    cascadeViewProjection: Mat4?,
    boundPipeline: DepthOnlyPipeline?,
): DepthOnlyPipeline? {
    val pipeline = resolvePipelineForDraw(prepared)
    val vBuffer = prepared.vertexBuffer
    val depthMaterial = prepared.depthMaterialBinding
    val needsMaterial = pipeline?.handle?.hasBindingGroup(0) == true
    val missingMaterial = needsMaterial && depthMaterial == null
    if (pipeline == null || vBuffer == null || missingMaterial) return boundPipeline
    if (boundPipeline !== pipeline) {
        recorder.bindPipeline(pipeline.handle)
        if (pipeline.hasCascadeBlock) {
            if (cascadeViewProjection != null) pipeline.writeCascade(cascade, cascadeViewProjection)
            recorder.bindMaterial(ShadowCascadePassBinding, pipeline.cascadeBinding(cascade))
        }
    }
    recorder.bindDepthDrawResources(prepared, vBuffer, needsMaterial, depthMaterial)
    return pipeline
}

private fun WebGpuCommandRecorder.bindDepthDrawResources(
    prepared: PreparedDraw,
    vertexBuffer: com.awakekt.awake.render.command.BufferHandle,
    needsMaterial: Boolean,
    depthMaterial: com.awakekt.awake.render.command.MaterialBinding?,
) {
    bindVertexBuffer(0, vertexBuffer)
    val instanceBuffer = prepared.instanceVertexBuffer
    if (instanceBuffer != null) {
        bindVertexBuffer(1, instanceBuffer)
        prepared.instanceColorBuffer?.let { bindVertexBuffer(2, it) }
        prepared.instanceFrameBuffer?.let { bindVertexBuffer(3, it) }
        if (prepared.jointPaletteBinding != null) {
            prepared.depthJointPaletteBinding?.let { bindMaterial(BindingSemantic.JointPalette, it) }
        }
    }
    if (needsMaterial && depthMaterial != null) bindMaterial(BindingSemantic.Material, depthMaterial)
    val indexBuffer = prepared.indexBuffer
    if (indexBuffer != null) {
        bindIndexBuffer(indexBuffer)
        drawIndexed(prepared.elementCount, prepared.instances)
    } else {
        draw(prepared.elementCount, prepared.instances)
    }
}

/** Marks every layer uninitialized after the underlying `depthTarget` is reallocated. */
internal fun DepthPrePassFeature.resetLayerState() {
    initializedLayers = BooleanArray(depthTarget.layers)
    dirtyLayers = BooleanArray(depthTarget.layers)
}

/** Each of [casters]' draw for this frame, through its own pipeline and its own group 0. */
@Suppress("LongParameterList")
private fun WebGpuCommandRecorder.recordContentCasters(
    casters: List<DepthPrePassFeature.ContentCaster>,
    cascade: Int,
    cascadeViewProjection: Mat4?,
    environment: GpuEnvironmentState,
    cameraEye: Vec3f?,
    castingOnly: Boolean,
    rangeStarts: IntArray,
    rangeCounts: IntArray,
) {
    for (index in casters.indices) {
        recordSingleContentCaster(
            caster = casters[index],
            cascade = cascade,
            cascadeViewProjection = cascadeViewProjection,
            environment = environment,
            cameraEye = cameraEye,
            castingOnly = castingOnly,
            rangeStarts = rangeStarts,
            rangeCounts = rangeCounts,
        )
    }
}

@Suppress("LongParameterList")
private fun WebGpuCommandRecorder.recordSingleContentCaster(
    caster: DepthPrePassFeature.ContentCaster,
    cascade: Int,
    cascadeViewProjection: Mat4?,
    environment: GpuEnvironmentState,
    cameraEye: Vec3f?,
    castingOnly: Boolean,
    rangeStarts: IntArray,
    rangeCounts: IntArray,
) {
    // One frame in flight, so one uniform slot: frame 0, as the scene pass records it.
    val prepared = caster.source.depthDraw(0, environment)
    val vertexBuffer = prepared?.vertexBuffer
    if (prepared == null || vertexBuffer == null) return
    val rangeCount = caster.source.depthDrawRanges(
        frameIndex = 0,
        environment = environment,
        viewProjection = cascadeViewProjection,
        cameraEye = cameraEye,
        castingOnly = castingOnly,
        outFirstIndices = rangeStarts,
        outIndexCounts = rangeCounts,
    )
    if (rangeCount == 0) return
    bindPipeline(caster.pipeline.handle)
    if (caster.pipeline.hasCascadeBlock) {
        if (cascadeViewProjection != null) caster.pipeline.writeCascade(cascade, cascadeViewProjection)
        bindMaterial(ShadowCascadePassBinding, caster.pipeline.cascadeBinding(cascade))
    }
    bindMaterial(BindingSemantic.Material, prepared.materialBinding)
    bindVertexBuffer(0, vertexBuffer)
    val indexBuffer = prepared.indexBuffer
    if (indexBuffer != null) {
        bindIndexBuffer(indexBuffer)
        if (rangeCount > 0) {
            for (r in 0 until rangeCount) {
                drawIndexed(rangeCounts[r], prepared.instances, rangeStarts[r])
            }
        } else {
            drawIndexed(prepared.elementCount, prepared.instances)
        }
    } else {
        draw(prepared.elementCount, prepared.instances)
    }
}

/** The casters' retained region in a cascade's pass. */
private const val CASTERS = "casters"

/** Upper bound on coalesced index runs returned by a single `ContentDepthSource.depthDrawRanges` call. */
private const val MAX_CONTENT_DEPTH_RANGES = 128

/** One view's cascade, the key its kept bundles go by. */
private data class ViewCascade(val view: Any, val cascade: Int)
