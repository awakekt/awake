/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.application

import com.awakekt.awake.asset.shaders.RenderPlan
import com.awakekt.awake.asset.shaders.ShaderSet
import com.awakekt.awake.asset.shaders.castsWithPrimaryDepthShader
import com.awakekt.awake.asset.shaders.keyedCasterLayout
import com.awakekt.awake.asset.shaders.skinnedDepthShaders
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.PipelineKey
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.ShadowDepthFormat
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.pipeline.CascadeUniformBuffers
import com.awakekt.awake.webgpu.pipeline.DepthOnlyPipeline
import com.awakekt.awake.webgpu.pipeline.DepthPrePassFeature
import com.awakekt.awake.webgpu.pipeline.WebGpuDepthPipelineSpec
import com.awakekt.awake.webgpu.texture.DepthTarget
import com.awakekt.awake.webgpu.texture.webGpuDepthFormat
import com.awakekt.awake.asset.shaders.ShaderStage as ShaderProgramStage

/** Inputs describing a WebGPU caster depth pass built over all caster kinds in [plan]. */
internal data class WebGpuCasterDepthPassConfig(
    val graphicsDevice: GraphicsDevice,
    val plan: RenderPlan,
    val target: DepthTarget,
    val primary: DepthOnlyPipeline,
    val primaryFormat: VertexFormat,
    val cascadeCount: Int,
    val shadowBias: Boolean,
    val sharedCascadeBuffers: CascadeUniformBuffers? = null,
)

/** Inputs describing a WebGPU layered comparison depth pass sharing one cascade uniform buffer set. */
internal data class WebGpuLayeredDepthPassConfig(
    val graphicsDevice: GraphicsDevice,
    val plan: RenderPlan,
    val primaryShaders: ShaderSet,
    val primaryFormat: VertexFormat,
    val cascadeCount: Int,
    val depthFormat: ShadowDepthFormat,
)

/**
 * A depth pass over every kind of caster [config]'s plan has a depth shader for: its primary
 * pipeline for the primary format, and the plan's depth variants for instanced, skinned, particle,
 * per-format and masked casters, each placed by the pass's own matrix.
 *
 * The shadow cascades and the camera's scene depth are both this pass, into their own targets. A
 * caster missing from the scene depth reads, to every effect that samples it, as whatever lies
 * behind it: depth fog fogged batched meshes as if they were the ground behind them.
 */
internal suspend fun casterDepthPass(config: WebGpuCasterDepthPassConfig): DepthPrePassFeature {
    val cascades = config.sharedCascadeBuffers ?: if (config.cascadeCount > 0) {
        CascadeUniformBuffers(config.graphicsDevice, config.cascadeCount)
    } else {
        null
    }
    val builtPipelines = ArrayList<DepthOnlyPipeline>()
    val builder = WebGpuDepthPipelineBuilder(config, cascades, builtPipelines)
    var completed = false
    return try {
        val formatPipelines = buildWebGpuFormatPipelines(config.plan, config.primaryFormat, builder)
        val keyedPipelines = buildWebGpuKeyedPipelines(config.plan, builder)
        val instancedFormatPipelines = buildWebGpuInstancedFormatPipelines(config.plan, builder)
        val variantPipelines = buildWebGpuVariantPipelines(config.plan, builder)
        val feature = DepthPrePassFeature(
            depthTarget = config.target,
            depthOnlyPipeline = config.primary,
            formatPipelines = formatPipelines,
            keyedVariantPipelines = keyedPipelines,
            instancedFormatPipelines = instancedFormatPipelines,
            variantPipelines = variantPipelines,
            ownedCascadeBuffers = cascades,
        )
        completed = true
        feature
    } finally {
        if (!completed) {
            builtPipelines.forEach(DepthOnlyPipeline::destroy)
            if (config.sharedCascadeBuffers == null) cascades?.destroy()
        }
    }
}

/**
 * Builds a layered comparison [DepthPrePassFeature] with a single [CascadeUniformBuffers] shared
 * between its primary pipeline and all caster variants, releasing partial allocations on failure.
 */
internal suspend fun buildLayeredDepthPrePass(config: WebGpuLayeredDepthPassConfig): DepthPrePassFeature {
    val sharedCascades = CascadeUniformBuffers(config.graphicsDevice, config.cascadeCount)
    var primaryDepth: DepthOnlyPipeline? = null
    var target: DepthTarget? = null
    var completed = false
    return try {
        val primary = DepthOnlyPipeline(
            WebGpuDepthPipelineSpec(
                graphicsDevice = config.graphicsDevice,
                shaderCode = config.primaryShaders.wgsl(),
                vertexFormat = config.primaryFormat,
                vertexEntryPoint = config.primaryShaders.webGpu.entryPoint(ShaderProgramStage.VERTEX),
                fragmentEntryPoint = config.primaryShaders.webGpu.entryPoint(ShaderProgramStage.FRAGMENT),
                cascadeCount = config.cascadeCount,
                bindingsByGroup = config.primaryShaders.webGpu.bindingsByGroup,
                bindingsMetadataAvailable = config.primaryShaders.webGpu.bindingsMetadataAvailable,
                depthFormat = webGpuDepthFormat(config.depthFormat),
                sharedCascadeBuffers = sharedCascades,
            ),
        )
        primaryDepth = primary
        val depthTarget = DepthTarget(
            config.graphicsDevice,
            size = DepthTarget.DORMANT_SIZE,
            layers = 1,
            arrayed = true,
            comparison = true,
            format = config.depthFormat,
        )
        target = depthTarget
        val feature = casterDepthPass(
            WebGpuCasterDepthPassConfig(
                graphicsDevice = config.graphicsDevice,
                plan = config.plan,
                target = depthTarget,
                primary = primary,
                primaryFormat = config.primaryFormat,
                cascadeCount = config.cascadeCount,
                shadowBias = true,
                sharedCascadeBuffers = sharedCascades,
            ),
        )
        completed = true
        feature
    } finally {
        if (!completed) {
            target?.destroy()
            primaryDepth?.destroy()
            sharedCascades.destroy()
        }
    }
}

private class WebGpuDepthPipelineBuilder(
    private val config: WebGpuCasterDepthPassConfig,
    private val cascades: CascadeUniformBuffers?,
    private val builtPipelines: MutableList<DepthOnlyPipeline>,
) {
    suspend fun build(
        shaders: ShaderSet,
        format: VertexFormat,
        variant: PipelineVariant = PipelineVariant.Opaque,
    ): DepthOnlyPipeline = DepthOnlyPipeline(
        WebGpuDepthPipelineSpec(
            graphicsDevice = config.graphicsDevice,
            shaderCode = shaders.wgsl(),
            vertexFormat = format,
            vertexEntryPoint = shaders.webGpu.entryPoint(ShaderProgramStage.VERTEX),
            fragmentEntryPoint = shaders.webGpu.entryPoint(ShaderProgramStage.FRAGMENT),
            cascadeCount = config.cascadeCount,
            variant = variant,
            bindingsByGroup = shaders.webGpu.bindingsByGroup,
            bindingsMetadataAvailable = shaders.webGpu.bindingsMetadataAvailable,
            shadowBias = config.shadowBias,
            depthFormat = config.target.textureFormat,
            sharedCascadeBuffers = cascades,
        ),
    ).also { builtPipelines += it }
}

private suspend fun buildWebGpuFormatPipelines(
    plan: RenderPlan,
    primaryFormat: VertexFormat,
    builder: WebGpuDepthPipelineBuilder,
): Map<VertexFormat, DepthOnlyPipeline> = buildMap {
    val casterShaders = plan.depthPrePassShaderSet
    if (casterShaders != null) {
        plan.scenePipelines
            .filter { it.castsWithPrimaryDepthShader(primaryFormat) }
            .forEach { put(it.vertexFormat, builder.build(casterShaders, it.vertexFormat)) }
    }
    plan.scenePipelines.forEach { scenePipeline ->
        val shaders = scenePipeline.skinnedDepthShaders() ?: return@forEach
        put(scenePipeline.vertexFormat, builder.build(shaders, scenePipeline.vertexFormat))
    }
}

private suspend fun buildWebGpuKeyedPipelines(
    plan: RenderPlan,
    builder: WebGpuDepthPipelineBuilder,
): Map<DepthRenderKey, DepthOnlyPipeline> = buildMap {
    plan.depthPrePassKeyedVariants.forEach { (key, variant) ->
        val (format, pipelineVariant) = key.keyedCasterLayout() ?: return@forEach
        put(key, builder.build(variant, format, pipelineVariant))
    }
}

private suspend fun buildWebGpuInstancedFormatPipelines(
    plan: RenderPlan,
    builder: WebGpuDepthPipelineBuilder,
): Map<VertexFormat, DepthOnlyPipeline> = buildMap {
    plan.scenePipelines
        .filter { it.key is PipelineKey.InstancedFormat || it.key == PipelineKey.SkinnedInstanced }
        .forEach { scenePipeline ->
            val shaders = scenePipeline.depthShaders ?: return@forEach
            put(scenePipeline.vertexFormat, builder.build(shaders, scenePipeline.vertexFormat, PipelineVariant.Instanced))
        }
}

private suspend fun buildWebGpuVariantPipelines(
    plan: RenderPlan,
    builder: WebGpuDepthPipelineBuilder,
): Map<DepthCasterKind, DepthOnlyPipeline> = buildMap {
    val variants = plan.depthPrePassVariants
    variants[DepthCasterKind.Instanced]?.let {
        put(DepthCasterKind.Instanced, builder.build(it, VertexFormat.PositionNormalColor, PipelineVariant.Instanced))
    }
    variants[DepthCasterKind.Skinned]?.let {
        put(DepthCasterKind.Skinned, builder.build(it, VertexFormat.PositionNormalColorSkin))
    }
    variants[DepthCasterKind.SkinnedInstanced]?.let {
        put(DepthCasterKind.SkinnedInstanced, builder.build(it, VertexFormat.PositionNormalColorSkin, PipelineVariant.Instanced))
    }
    variants[DepthCasterKind.Particle]?.let {
        put(DepthCasterKind.Particle, builder.build(it, VertexFormat.PositionUv, PipelineVariant.AlphaBlendedParticle))
    }
}
