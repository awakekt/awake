/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.application

import com.awakekt.awake.asset.shaders.RenderPlan
import com.awakekt.awake.asset.shaders.ShaderSet
import com.awakekt.awake.asset.shaders.ShaderStage
import com.awakekt.awake.asset.shaders.castsWithPrimaryDepthShader
import com.awakekt.awake.asset.shaders.entryPoint
import com.awakekt.awake.asset.shaders.keyedCasterLayout
import com.awakekt.awake.asset.shaders.skinnedDepthShaders
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.render.passes.uniforms.MAX_SHADOW_TARGET_LAYERS
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.FrontFace
import com.awakekt.awake.render.pipeline.PipelineKey
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.handles.DescriptorSetLayoutHandle
import com.awakekt.awake.vulkan.pipeline.CascadeUniformSlots
import com.awakekt.awake.vulkan.pipeline.DepthOnlyPipeline
import com.awakekt.awake.vulkan.pipeline.DepthPrePassFeature
import com.awakekt.awake.vulkan.pipeline.ShaderPair
import com.awakekt.awake.vulkan.pipeline.VulkanDepthPipelineSpec
import com.awakekt.awake.vulkan.texture.DepthTarget

/** Inputs describing a Vulkan caster depth pass built over all caster kinds in [plan]. */
internal data class VulkanCasterDepthPass(
    val graphicsDevice: GraphicsDevice,
    val plan: RenderPlan,
    val map: DepthTarget,
    val primaryShaders: ShaderSet,
    val primaryFormat: VertexFormat,
    val pipelineDescriptorSetLayout: DescriptorSetLayoutHandle,
    val skinnedInstanceDescriptorSetLayout: DescriptorSetLayoutHandle?,
    val framesInFlight: Int,
    val shadowBias: Boolean,
    val emptySetLayout: () -> DescriptorSetLayoutHandle,
    val loadShaderPair: suspend (ShaderSet) -> ShaderPair,
)

/**
 * Builds a Vulkan depth pass into [config]'s target over every caster kind declared in its plan,
 * sharing one [CascadeUniformSlots] across all generated [DepthOnlyPipeline] variants.
 */
internal suspend fun buildVulkanCasterDepthPass(config: VulkanCasterDepthPass): DepthPrePassFeature {
    // Every layer the array can grow to: it holds none until a light casts (#1688, #1698).
    val sharedCascades = CascadeUniformSlots(
        graphicsDevice = config.graphicsDevice,
        cascadeCount = MAX_SHADOW_TARGET_LAYERS,
        framesInFlight = config.framesInFlight,
    )
    val builtPipelines = ArrayList<DepthOnlyPipeline>()
    val builder = VulkanDepthPipelineBuilder(config, sharedCascades, builtPipelines)
    var completed = false
    return try {
        val formatPipelines = buildFormatDepthPipelines(config.plan, config.primaryFormat, builder)
        val keyedPipelines = buildKeyedDepthPipelines(config, builder)
        val instancedFormatPipelines = buildInstancedFormatDepthPipelines(config, builder)
        val variantPipelines = buildVariantDepthPipelines(config, builder)
        val feature = DepthPrePassFeature(
            config.map,
            builder.build(config.primaryShaders, config.primaryFormat),
            variantPipelines,
            formatPipelines,
            keyedPipelines,
            instancedFormatPipelines,
            ownedCascadeSlots = sharedCascades,
        )
        completed = true
        feature
    } finally {
        if (!completed) {
            builtPipelines.forEach(DepthOnlyPipeline::destroy)
            sharedCascades.destroy()
        }
    }
}

private class VulkanDepthPipelineBuilder(
    private val config: VulkanCasterDepthPass,
    private val sharedCascades: CascadeUniformSlots,
    private val builtPipelines: MutableList<DepthOnlyPipeline>,
) {
    suspend fun build(
        shaders: ShaderSet,
        format: VertexFormat,
        variant: PipelineVariant = PipelineVariant.Opaque,
        extraLayouts: List<DescriptorSetLayoutHandle> = emptyList(),
        hasFragmentStage: Boolean = false,
    ): DepthOnlyPipeline = DepthOnlyPipeline(
        VulkanDepthPipelineSpec(
            graphicsDevice = config.graphicsDevice,
            renderPass = config.map.renderPass,
            descriptorSetLayout = config.pipelineDescriptorSetLayout,
            shaders = config.loadShaderPair(shaders),
            vertexFormat = format,
            targetSize = config.map.size,
            vertexEntryPoint = shaders.vulkan.entryPoint(ShaderStage.VERTEX),
            fragmentEntryPoint = shaders.vulkan.entryPoint(ShaderStage.FRAGMENT),
            cascadeCount = MAX_SHADOW_TARGET_LAYERS,
            framesInFlight = config.framesInFlight,
            variant = variant,
            frontFace = FrontFace.CounterClockwise,
            extraDescriptorSetLayouts = extraLayouts,
            shadowBias = config.shadowBias,
            hasFragmentStage = hasFragmentStage,
            sharedCascadeSlots = sharedCascades,
        ),
    ).also { builtPipelines += it }
}

private suspend fun buildFormatDepthPipelines(
    plan: RenderPlan,
    primaryFormat: VertexFormat,
    builder: VulkanDepthPipelineBuilder,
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

private suspend fun buildKeyedDepthPipelines(
    config: VulkanCasterDepthPass,
    builder: VulkanDepthPipelineBuilder,
): Map<DepthRenderKey, DepthOnlyPipeline> = buildMap {
    config.plan.depthPrePassKeyedVariants.forEach { (key, variant) ->
        val (format, pipelineVariant) = key.keyedCasterLayout() ?: return@forEach
        val needsFragment = key.alphaMode == AlphaMode.Masked
        val extraLayouts = if (key.kind == DepthCasterKind.SkinnedInstanced) {
            val palette = requireNotNull(config.skinnedInstanceDescriptorSetLayout) {
                "Skinned-instanced masked depth requires the joint-palette descriptor layout."
            }
            listOf(config.emptySetLayout(), palette)
        } else {
            emptyList()
        }
        put(key, builder.build(variant, format, pipelineVariant, extraLayouts = extraLayouts, hasFragmentStage = needsFragment))
    }
}

private suspend fun buildInstancedFormatDepthPipelines(
    config: VulkanCasterDepthPass,
    builder: VulkanDepthPipelineBuilder,
): Map<VertexFormat, DepthOnlyPipeline> = buildMap {
    config.plan.scenePipelines
        .filter { it.key is PipelineKey.InstancedFormat || it.key == PipelineKey.SkinnedInstanced }
        .forEach { scenePipeline ->
            val shaders = scenePipeline.depthShaders ?: return@forEach
            val extraLayouts = if (scenePipeline.vertexFormat.isSkinned) {
                val palette = requireNotNull(config.skinnedInstanceDescriptorSetLayout) {
                    "Skinned-instanced depth requires the joint-palette descriptor layout."
                }
                listOf(config.emptySetLayout(), palette)
            } else {
                emptyList()
            }
            put(
                scenePipeline.vertexFormat,
                builder.build(shaders, scenePipeline.vertexFormat, PipelineVariant.Instanced, extraLayouts = extraLayouts),
            )
        }
}

private suspend fun buildVariantDepthPipelines(
    config: VulkanCasterDepthPass,
    builder: VulkanDepthPipelineBuilder,
): Map<DepthCasterKind, DepthOnlyPipeline> = buildMap {
    val variants = config.plan.depthPrePassVariants
    variants[DepthCasterKind.Instanced]?.let {
        put(DepthCasterKind.Instanced, builder.build(it, VertexFormat.PositionNormalColor, PipelineVariant.Instanced))
    }
    variants[DepthCasterKind.Skinned]?.let {
        put(DepthCasterKind.Skinned, builder.build(it, VertexFormat.PositionNormalColorSkin))
    }
    variants[DepthCasterKind.SkinnedInstanced]?.let {
        val palette = requireNotNull(config.skinnedInstanceDescriptorSetLayout) {
            "Skinned-instanced depth requires the joint-palette descriptor layout."
        }
        put(
            DepthCasterKind.SkinnedInstanced,
            builder.build(it, VertexFormat.PositionNormalColorSkin, PipelineVariant.Instanced, listOf(config.emptySetLayout(), palette)),
        )
    }
    variants[DepthCasterKind.Particle]?.let {
        put(DepthCasterKind.Particle, builder.build(it, VertexFormat.PositionUv, PipelineVariant.AlphaBlendedParticle))
    }
}
