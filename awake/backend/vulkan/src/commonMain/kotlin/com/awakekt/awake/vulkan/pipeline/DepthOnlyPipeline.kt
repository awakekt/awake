/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.pipeline

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.render.passes.SHADOW_DEPTH_BIAS_CONSTANT
import com.awakekt.awake.render.passes.SHADOW_DEPTH_BIAS_SLOPE
import com.awakekt.awake.render.passes.uniforms.CascadePassUniformLayout
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.FrontFace
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.render.renderer.UniformWriter
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.debug.PerFrameUniformSlots
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.enums.VkCullModeFlagBits
import com.awakekt.awake.vulkan.enums.VkDynamicState
import com.awakekt.awake.vulkan.enums.VkFrontFace
import com.awakekt.awake.vulkan.enums.VkPrimitiveTopology
import com.awakekt.awake.vulkan.enums.VkShaderStageFlagBits
import com.awakekt.awake.vulkan.enums.VkVertexInputRate
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.handles.DescriptorSetLayoutHandle
import com.awakekt.awake.vulkan.models.VkExtent2D
import com.awakekt.awake.vulkan.models.VkOffset2D
import com.awakekt.awake.vulkan.models.VkRect2D
import com.awakekt.awake.vulkan.models.VkViewport
import com.awakekt.awake.vulkan.models.info.VkGraphicsPipelineCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineCacheCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineColorBlendStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineDepthStencilStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineDynamicStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineInputAssemblyStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineLayoutCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineMultisampleStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineRasterizationStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineShaderStageCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineVertexInputStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineViewportStateCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkVertexInputAttributeDescription
import com.awakekt.awake.vulkan.models.info.pipeline.VkVertexInputBindingDescription

/**
 * A colorless twin of [RenderPipeline], for rendering into a [DepthTarget]: no fragment output,
 * no color attachment and no color-blend state, because that target's render pass has depth
 * only.
 *
 * Takes the caller's `descriptorSetLayout` rather than declaring one, so its pipeline layout is
 * binding-compatible with whatever descriptor set the caller already writes -- a depth-only
 * vertex shader can then read a transform straight out of the main pass's own uniform buffer
 * instead of needing a second per-draw scheme. Takes the caller's [vertexFormat] for the same
 * reason: it draws the same meshes without a second vertex buffer.
 *
 * `cullMode = NONE`, not front-face culling. Culling either winding is only safe when a mesh's
 * winding is guaranteed outward-consistent per face, and this repo's are not (see
 * [RenderPipeline]'s own rasterization-state comment) -- culling would punch holes in the
 * rendered geometry. The cascade pass instead applies the contract's rasterizer depth bias --
 * see `SHADOW_DEPTH_BIAS_CONSTANT` for why the source pass, not the sampling shader, is where
 * slope belongs.
 */
class DepthOnlyPipeline internal constructor(
    spec: VulkanDepthPipelineSpec,
) : VulkanPipelineHandle {
    /** Vertex layout this pipeline binds. */
    val vertexFormat: VertexFormat = spec.vertexFormat

    /**
     * Which triangle winding this pipeline treats as front-facing; it must agree with the winding
     * of the geometry it renders.
     */
    val frontFace: FrontFace = spec.frontFace

    constructor(
        graphicsDevice: GraphicsDevice,
        renderPass: Long,
        descriptorSetLayout: DescriptorSetLayoutHandle,
        shaders: ShaderPair,
        vertexFormat: VertexFormat,
        targetSize: Int,
        vertexEntryPoint: String = "vertexMain",
        fragmentEntryPoint: String = "fragmentMain",
        /**
         * How many cascades this pass renders -- one slot each in its own set-1 block.
         *
         * The block exists because the pass draws the same meshes once per cascade, and the matrix
         * differs between those draws. A per-draw uniform is written once a frame and cannot say
         * two things.
         */
        cascadeCount: Int = 0,
        /**
         * Frames the renderer keeps in flight. Each gets its own cascade slots: the CPU records the
         * next frame while the GPU may not yet have drawn this one's shadow maps.
         */
        framesInFlight: Int = 1,
        variant: PipelineVariant = PipelineVariant.Opaque,
        /**
         * Which triangle winding this pipeline treats as front-facing; it must agree with the winding
         * of the geometry it renders.
         */
        frontFace: FrontFace = FrontFace.CounterClockwise,
        extraDescriptorSetLayouts: List<DescriptorSetLayoutHandle> = emptyList(),
        /**
         * Whether a pipeline with a cascade block biases its depth against shadow acne. The scene-depth
         * pass places its casters by a pass matrix too, but feeds raw depth to depth fog: it passes false.
         */
        shadowBias: Boolean = true,
    ) : this(
        VulkanDepthPipelineSpec(
            graphicsDevice = graphicsDevice,
            renderPass = renderPass,
            descriptorSetLayout = descriptorSetLayout,
            shaders = shaders,
            vertexFormat = vertexFormat,
            targetSize = targetSize,
            vertexEntryPoint = vertexEntryPoint,
            fragmentEntryPoint = fragmentEntryPoint,
            cascadeCount = cascadeCount,
            framesInFlight = framesInFlight,
            variant = variant,
            frontFace = frontFace,
            extraDescriptorSetLayouts = extraDescriptorSetLayouts,
            shadowBias = shadowBias,
            hasFragmentStage = true,
            sharedCascadeSlots = null,
        ),
    )

    private val device = spec.graphicsDevice.device

    /** The [DepthPrePassFeature] that owns this pipeline, for O(1) ownership checks on pre-resolved draws. */
    internal var ownerFeature: DepthPrePassFeature? = null

    private val ownsCascadeSlots: Boolean = spec.sharedCascadeSlots == null && spec.cascadeCount > 0

    /**
     * One slot per cascade per frame in flight, plus the offscreen frame: its matrix, and the
     * descriptor set naming it. Shared across every pipeline in a depth pass when provided, or
     * owned privately by standalone callers.
     */
    internal val cascadeUniforms: CascadeUniformSlots? = spec.sharedCascadeSlots ?: if (spec.cascadeCount > 0) {
        CascadeUniformSlots(spec.graphicsDevice, spec.cascadeCount, spec.framesInFlight)
    } else {
        null
    }

    /** Whether this pipeline's shader declares the pass-scoped cascade block. `scene_depth`
     * renders once from the camera and declares none. */
    val hasCascadeBlock: Boolean get() = cascadeUniforms != null

    /** [cascade]'s descriptor set for [frameIndex], to bind at set 1 before rendering it. */
    fun cascadeBinding(frameIndex: Int, cascade: Int): Long =
        requireNotNull(cascadeUniforms) { "This depth pipeline has no cascade block to bind." }.binding(frameIndex, cascade)

    /** Writes [viewProjection] as the matrix [cascade] renders with in [frameIndex]; a no-op without a block. */
    fun writeCascade(frameIndex: Int, cascade: Int, viewProjection: Mat4) {
        cascadeUniforms?.write(frameIndex, cascade, viewProjection)
    }

    /**
     * The `VkPipelineLayout` the pipeline was built with. Descriptor sets for it bind against this
     * layout; it is destroyed with the pipeline.
     */
    var pipelineLayout: Long = 0
        private set
    private var pipelineCache: Long = 0
    private var ownsPipelineCache: Boolean = false
    private var graphicsPipeline: LongArray = longArrayOf()

    override val pipelineHandle: Long get() = graphicsPipeline[0]
    override val pipelineLayoutHandle: Long get() = pipelineLayout
    override val engineBoundSemantics: Set<BindingSemantic> = emptySet()
    override val bindingLayout: BindingLayout = BindingLayout.Standard

    // See RenderPipeline's own init doc comment -- same partial-creation-leak guard.
    init {
        val graphicsDevice = spec.graphicsDevice
        val renderPass = spec.renderPass
        val descriptorSetLayout = spec.descriptorSetLayout
        val shaders = spec.shaders
        val targetSize = spec.targetSize
        val vertexEntryPoint = spec.vertexEntryPoint
        val fragmentEntryPoint = spec.fragmentEntryPoint
        val cascadeCount = spec.cascadeCount
        val variant = spec.variant
        val extraDescriptorSetLayouts = spec.extraDescriptorSetLayouts
        val shadowBias = spec.shadowBias
        val hasFragmentStage = spec.hasFragmentStage
        try {
            // Opaque depth-only casters omit the fragment stage completely so hardware can run
            // double-rate Z-only rasterization without scheduling empty fragment warps. Masked
            // casters keep the fragment stage for alpha discard.
            val fragShaderModule = if (hasFragmentStage) {
                createShaderModule(device, shaders.fragment.toShaderIntArray())
            } else {
                0L
            }
            val vertShaderModule = createShaderModule(device, shaders.vertex.toShaderIntArray())

            val shaderStages = if (hasFragmentStage) {
                arrayOf(
                    VkPipelineShaderStageCreateInfo(
                        stage = VkShaderStageFlagBits.FRAGMENT,
                        module = fragShaderModule,
                        pName = fragmentEntryPoint,
                    ),
                    VkPipelineShaderStageCreateInfo(
                        stage = VkShaderStageFlagBits.VERTEX,
                        module = vertShaderModule,
                        pName = vertexEntryPoint,
                    ),
                )
            } else {
                arrayOf(
                    VkPipelineShaderStageCreateInfo(
                        stage = VkShaderStageFlagBits.VERTEX,
                        module = vertShaderModule,
                        pName = vertexEntryPoint,
                    ),
                )
            }

            val bindings = mutableListOf<VkVertexInputBindingDescription>()
            val attributes = vertexFormat.entries.mapTo(mutableListOf()) { entry ->
                VkVertexInputAttributeDescription(
                    location = entry.attribute.location,
                    binding = 0,
                    format = entry.attribute.format.toVkFormat(),
                    offset = entry.offsetBytes,
                )
            }
            if (vertexFormat.attributes.isNotEmpty()) {
                bindings += VkVertexInputBindingDescription(
                    binding = 0,
                    stride = vertexFormat.strideBytes,
                    inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_VERTEX,
                )
            }
            if (variant.instanced) {
                val firstLocation = (vertexFormat.attributes.maxOfOrNull { it.location } ?: -1) + 1
                bindings += VkVertexInputBindingDescription(
                    binding = 1,
                    stride = 4 * 4 * Float.SIZE_BYTES,
                    inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_INSTANCE,
                )
                repeat(4) { row ->
                    attributes += VkVertexInputAttributeDescription(
                        location = firstLocation + row,
                        binding = 1,
                        format = com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_R32G32B32A32_SFLOAT,
                        offset = row * 4 * Float.SIZE_BYTES,
                    )
                }
                if (variant.instanceAlpha) {
                    bindings += VkVertexInputBindingDescription(
                        binding = 2,
                        stride = 4 * Float.SIZE_BYTES,
                        inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_INSTANCE,
                    )
                    attributes += VkVertexInputAttributeDescription(
                        location = firstLocation + 4,
                        binding = 2,
                        format = com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_R32G32B32A32_SFLOAT,
                        offset = 0,
                    )
                }
                if (variant.instanceFrame) {
                    bindings += VkVertexInputBindingDescription(
                        binding = 3,
                        stride = Float.SIZE_BYTES,
                        inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_INSTANCE,
                    )
                    attributes += VkVertexInputAttributeDescription(
                        location = firstLocation + 5,
                        binding = 3,
                        format = com.awakekt.awake.vulkan.enums.VkFormat.VK_FORMAT_R32_SFLOAT,
                        offset = 0,
                    )
                }
            }
            val vertexInputInfo = arrayOf(
                VkPipelineVertexInputStateCreateInfo(
                    pVertexBindingDescriptions = bindings.toTypedArray(),
                    pVertexAttributeDescriptions = attributes.toTypedArray(),
                ),
            )

            val dynamicInfo = arrayOf(
                VkPipelineDynamicStateCreateInfo(
                    pDynamicStates = arrayOf(VkDynamicState.VK_DYNAMIC_STATE_VIEWPORT, VkDynamicState.VK_DYNAMIC_STATE_SCISSOR),
                ),
            )

            val viewportInfo = arrayOf(
                VkPipelineViewportStateCreateInfo(
                    pViewports = arrayOf(VkViewport(width = targetSize.toFloat(), height = targetSize.toFloat())),
                    pScissors = arrayOf(VkRect2D(offset = VkOffset2D(), extent = VkExtent2D(targetSize, targetSize))),
                ),
            )

            val depthStencil = arrayOf(VkPipelineDepthStencilStateCreateInfo())
            val multisamplingInfo = arrayOf(VkPipelineMultisampleStateCreateInfo())
            val inputAssemblyInfo = arrayOf(
                VkPipelineInputAssemblyStateCreateInfo(
                    topology = VkPrimitiveTopology.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                    primitiveRestartEnable = false,
                ),
            )
            // Bias only the cascade (light-space) pass: the scene-depth pass feeds depth_fog,
            // which reads raw depth, and a biased fog plane reads as the whole world shifted.
            // The light-space pass also clamps depth where the device can: a caster between the
            // light and a cascade's near plane is flattened onto that plane instead of clipped, so
            // it still shades what the cascade holds. Without the feature the scene compiler pulls
            // the near plane back to the casters instead (`GpuDrawPreparer.clampsShadowDepth`).
            val rasterizationInfo = arrayOf(
                VkPipelineRasterizationStateCreateInfo(
                    depthClampEnable = cascadeCount > 0 && shadowBias && graphicsDevice.depthClamp,
                    cullMode = VkCullModeFlagBits.VK_CULL_MODE_NONE.value,
                    frontFace = when (frontFace) {
                        FrontFace.CounterClockwise -> VkFrontFace.VK_FRONT_FACE_COUNTER_CLOCKWISE
                        FrontFace.Clockwise -> VkFrontFace.VK_FRONT_FACE_CLOCKWISE
                    },
                    lineWidth = 1f,
                    depthBiasEnable = cascadeCount > 0 && shadowBias,
                    depthBiasConstantFactor = if (cascadeCount > 0 && shadowBias) SHADOW_DEPTH_BIAS_CONSTANT else 0f,
                    depthBiasSlopeFactor = if (cascadeCount > 0 && shadowBias) SHADOW_DEPTH_BIAS_SLOPE else 0f,
                ),
            )
            // No color attachments in DepthTarget's render pass, so no blend attachments either.
            val colorBlendInfo = arrayOf(VkPipelineColorBlendStateCreateInfo(pAttachments = arrayOf()))

            pipelineLayout = Vulkan.vkCreatePipelineLayout(
                device,
                VkPipelineLayoutCreateInfo(
                    pSetLayouts = listOfNotNull(
                        descriptorSetLayout.handle,
                        cascadeUniforms?.descriptorSetLayout,
                    ).plus(extraDescriptorSetLayouts.map { it.handle }).toTypedArray(),
                ),
            )

            val createInfos = arrayOf(
                VkGraphicsPipelineCreateInfo(
                    pStages = shaderStages,
                    pVertexInputState = vertexInputInfo,
                    pInputAssemblyState = inputAssemblyInfo,
                    pViewportState = viewportInfo,
                    pRasterizationState = rasterizationInfo,
                    pMultisampleState = multisamplingInfo,
                    pColorBlendState = colorBlendInfo,
                    pDepthStencilState = depthStencil,
                    pDynamicState = dynamicInfo,
                    layout = pipelineLayout,
                    renderPass = renderPass,
                    subpass = 0,
                    basePipelineHandle = 0,
                    basePipelineIndex = -1,
                ),
            )
            val sharedCache = graphicsDevice.sharedPipelineCache
            if (sharedCache != 0L) {
                pipelineCache = sharedCache
                ownsPipelineCache = false
            } else {
                pipelineCache = Vulkan.vkCreatePipelineCache(device, VkPipelineCacheCreateInfo())
                ownsPipelineCache = true
            }
            graphicsPipeline = Vulkan.vkCreateGraphicsPipelines(device, pipelineCache, createInfos)

            if (fragShaderModule != 0L) Vulkan.vkDestroyShaderModule(device, fragShaderModule)
            Vulkan.vkDestroyShaderModule(device, vertShaderModule)
        } catch (e: Throwable) {
            destroy()
            throw e
        }
    }

    /**
     * Binds the depth-only pipeline. Descriptor sets and vertex buffers are bound separately.
     *
     * @param commandBuffer The command buffer being recorded, inside a depth render pass.
     */
    fun bind(commandBuffer: Long) {
        VulkanCommands.vkCmdBindGraphicsPipeline(commandBuffer, graphicsPipeline[0])
    }

    /**
     * Destroys the owned cascade uniform slots, the pipeline, its layout and its cache. Also what
     * the constructor calls to release a partly built pipeline before rethrowing.
     */
    fun destroy() {
        if (ownsCascadeSlots) cascadeUniforms?.destroy()
        graphicsPipeline.forEach { Vulkan.vkDestroyPipeline(device, it) }
        Vulkan.vkDestroyPipelineLayout(device, pipelineLayout)
        if (ownsPipelineCache && pipelineCache != 0L) {
            Vulkan.vkDestroyPipelineCache(device, pipelineCache)
        }
    }
}

/**
 * Pass-scoped cascade uniform slots shared across every [DepthOnlyPipeline] in a depth pass so one
 * reusable [UniformWriter] and one GPU buffer write per active cascade serve all caster variants.
 */
internal class CascadeUniformSlots(
    graphicsDevice: GraphicsDevice,
    val cascadeCount: Int,
    framesInFlight: Int,
) {
    private val slots = PerFrameUniformSlots(
        graphicsDevice = graphicsDevice,
        uniformBytes = CascadePassUniformLayout.total * Float.SIZE_BYTES,
        stageFlags = VkShaderStageFlagBits.VERTEX.value,
        framesInFlight = cascadeCount * (framesInFlight + 1),
    )
    private val writer = UniformWriter(CascadePassUniformLayout)

    val descriptorSetLayout: Long get() = slots.descriptorSetLayout

    /** Actual mapped-memory cascade writes issued over this slot table's lifetime, for tests. */
    var writes: Long = 0L
        private set

    fun binding(frameIndex: Int, cascade: Int): Long =
        slots[frameIndex * cascadeCount + cascade].descriptorSetHandle

    fun write(frameIndex: Int, cascade: Int, viewProjection: Mat4) {
        val data = writer.reset().put(UniformFields.CascadeViewProjection, viewProjection).build()
        if (slots.writeChanged(frameIndex * cascadeCount + cascade, data)) writes += 1L
    }

    fun destroy() {
        slots.destroy()
    }
}

/** Configuration for constructing an internal Vulkan [DepthOnlyPipeline] with optional shared cascades. */
internal class VulkanDepthPipelineSpec(
    val graphicsDevice: GraphicsDevice,
    val renderPass: Long,
    val descriptorSetLayout: DescriptorSetLayoutHandle,
    val shaders: ShaderPair,
    val vertexFormat: VertexFormat,
    val targetSize: Int,
    val vertexEntryPoint: String = "vertexMain",
    val fragmentEntryPoint: String = "fragmentMain",
    val cascadeCount: Int = 0,
    val framesInFlight: Int = 1,
    val variant: PipelineVariant = PipelineVariant.Opaque,
    val frontFace: FrontFace = FrontFace.CounterClockwise,
    val extraDescriptorSetLayouts: List<DescriptorSetLayoutHandle> = emptyList(),
    val shadowBias: Boolean = true,
    val hasFragmentStage: Boolean = true,
    val sharedCascadeSlots: CascadeUniformSlots? = null,
)
