/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.ui

import com.awakekt.awake.core.graphics2d.BlendMode
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.font.samplingInfo
import com.awakekt.awake.render.passes2d.UiPipelineKind
import com.awakekt.awake.render.passes2d.UiUniformLayouts
import com.awakekt.awake.render.passes2d.uiFontInfo
import com.awakekt.awake.render.passes2d.uiUniformFloats
import com.awakekt.awake.render.pipeline.UiPipelineDescriptor
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.vulkan.VK_SUBPASS_EXTERNAL
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.device.SMALL_UBO_REBAR_MIN_HEAP_BYTES
import com.awakekt.awake.vulkan.device.allocateHostVisibleBufferMemory
import com.awakekt.awake.vulkan.enums.VkAttachmentLoadOp
import com.awakekt.awake.vulkan.enums.VkBlendFactor
import com.awakekt.awake.vulkan.enums.VkColorComponentFlagBits
import com.awakekt.awake.vulkan.enums.VkCompareOp
import com.awakekt.awake.vulkan.enums.VkCullModeFlagBits
import com.awakekt.awake.vulkan.enums.VkDynamicState
import com.awakekt.awake.vulkan.enums.VkFrontFace
import com.awakekt.awake.vulkan.enums.VkImageLayout
import com.awakekt.awake.vulkan.enums.VkPipelineBindPoint
import com.awakekt.awake.vulkan.enums.VkPolygonMode
import com.awakekt.awake.vulkan.enums.VkPrimitiveTopology
import com.awakekt.awake.vulkan.enums.VkSampleCountFlagBits
import com.awakekt.awake.vulkan.enums.VkShaderStageFlagBits
import com.awakekt.awake.vulkan.enums.VkVertexInputRate
import com.awakekt.awake.vulkan.enums.flags.VkAccessFlagBits
import com.awakekt.awake.vulkan.enums.flags.VkMemoryPropertyFlagBits
import com.awakekt.awake.vulkan.enums.flags.VkPipelineStageFlagBits
import com.awakekt.awake.vulkan.gen.VulkanBuffers
import com.awakekt.awake.vulkan.gen.VulkanCommands
import com.awakekt.awake.vulkan.gen.VulkanDescriptors
import com.awakekt.awake.vulkan.models.VkAttachmentDescription
import com.awakekt.awake.vulkan.models.VkAttachmentReference
import com.awakekt.awake.vulkan.models.VkRect2D
import com.awakekt.awake.vulkan.models.VkSubpassDependency
import com.awakekt.awake.vulkan.models.VkViewport
import com.awakekt.awake.vulkan.models.info.VkBufferCreateInfo
import com.awakekt.awake.vulkan.models.info.VkBufferUsageFlagBits
import com.awakekt.awake.vulkan.models.info.VkDescriptorBufferInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorImageInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorPoolCreateInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorPoolSize
import com.awakekt.awake.vulkan.models.info.VkDescriptorSetLayoutBinding
import com.awakekt.awake.vulkan.models.info.VkDescriptorSetLayoutCreateInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorType
import com.awakekt.awake.vulkan.models.info.VkGraphicsPipelineCreateInfo
import com.awakekt.awake.vulkan.models.info.VkMemoryAllocateInfo
import com.awakekt.awake.vulkan.models.info.VkRenderPassCreateInfo
import com.awakekt.awake.vulkan.models.info.VkSubpassDescription
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineCacheCreateInfo
import com.awakekt.awake.vulkan.models.info.pipeline.VkPipelineColorBlendAttachmentState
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
import com.awakekt.awake.vulkan.pipeline.ShaderPair
import com.awakekt.awake.vulkan.pipeline.createShaderModule
import com.awakekt.awake.vulkan.pipeline.toShaderIntArray
import com.awakekt.awake.vulkan.pipeline.toVkFormat
import com.awakekt.awake.vulkan.swapchain.SwapchainManager
import com.awakekt.awake.vulkan.texture.Texture

/**
 * Unified UI overlay pipeline -- handles colored quads, rounded quads, font glyphs, and textures.
 */
class UiRenderPipeline(
    graphicsDevice: GraphicsDevice,
    private val swapchainManager: SwapchainManager,
    vertShaderCode: ByteArray,
    fragShaderCode: ByteArray,
    /**
     * Which UI primitive this pipeline draws, which fixes its vertex layout and descriptor-set
     * shape.
     */
    val kind: UiPipelineKind = UiPipelineKind.Quad,
    /**
     * Whether the pipeline samples a texture, which is true for the texture and glyph variants.
     * A texture pipeline binds its image per draw through [bindMaterial]; a glyph pipeline binds a
     * font's atlas through [bindFontAtlas].
     */
    val hasTexture: Boolean = false,
    externalRenderPass: Long? = null,
    private val framesInFlight: Int = 1,
    private val blendMode: BlendMode = BlendMode.SourceOver,
    private val premultiplied: Boolean = false,
    /** Fullscreen two-texture composite instead of a regular UI primitive pipeline. */
    private val targetComposite: Boolean = false,
    private val vertexEntryPoint: String = "vertexMain",
    private val fragmentEntryPoint: String = "fragmentMain",
) {
    constructor(
        graphicsDevice: GraphicsDevice,
        swapchainManager: SwapchainManager,
        vertShaderCode: ByteArray,
        fragShaderCode: ByteArray,
        descriptor: UiPipelineDescriptor,
        externalRenderPass: Long? = null,
        framesInFlight: Int = 1,
    ) : this(
        graphicsDevice = graphicsDevice,
        swapchainManager = swapchainManager,
        vertShaderCode = vertShaderCode,
        fragShaderCode = fragShaderCode,
        kind = when (descriptor.variant) {
            com.awakekt.awake.render.pipeline.UiPipelineVariant.Quad -> UiPipelineKind.Quad
            com.awakekt.awake.render.pipeline.UiPipelineVariant.RoundedQuad -> UiPipelineKind.RoundedQuad
            com.awakekt.awake.render.pipeline.UiPipelineVariant.Glyph -> UiPipelineKind.Glyph
            com.awakekt.awake.render.pipeline.UiPipelineVariant.Texture -> UiPipelineKind.Texture
            com.awakekt.awake.render.pipeline.UiPipelineVariant.TargetComposite -> UiPipelineKind.Quad
            com.awakekt.awake.render.pipeline.UiPipelineVariant.DecoratedGlyph -> UiPipelineKind.DecoratedGlyph
        },
        hasTexture = descriptor.variant == com.awakekt.awake.render.pipeline.UiPipelineVariant.Texture ||
            descriptor.variant == com.awakekt.awake.render.pipeline.UiPipelineVariant.Glyph ||
            descriptor.variant == com.awakekt.awake.render.pipeline.UiPipelineVariant.DecoratedGlyph,
        externalRenderPass = externalRenderPass,
        framesInFlight = framesInFlight,
        blendMode = descriptor.blendMode,
        premultiplied = descriptor.isPremultiplied,
        targetComposite = descriptor.variant == com.awakekt.awake.render.pipeline.UiPipelineVariant.TargetComposite,
    )

    private val graphicsDevice = graphicsDevice
    private val device get() = graphicsDevice.device
    private val physicalDevice get() = graphicsDevice.physicalDevice

    /**
     * The render pass the pipeline was built against: the caller's, or one this pipeline created
     * and destroys itself.
     */
    var renderPass: Long = 0
        private set
    private var descriptorSetLayout: Long = 0
    private var descriptorPool: Long = 0
    private var descriptorSet: Long = 0
    private var screenSizeBuffer: Long = 0
    private var screenSizeBufferMemory: Long = 0
    private var screenSizeMappedPtr: Long = 0
    private var pipelineLayout: Long = 0
    private var pipelineCache: Long = 0
    private var ownsPipelineCache: Boolean = false
    private var graphicsPipeline: LongArray = longArrayOf()
    private var currentVertShaderCode: ByteArray = vertShaderCode
    private var currentFragShaderCode: ByteArray = fragShaderCode
    private var currentVertexEntryPoint: String = vertexEntryPoint
    private var currentFragmentEntryPoint: String = fragmentEntryPoint
    private var pendingShaders: ShaderPair? = null
    private var pendingVertexEntryPoint: String? = null
    private var pendingFragmentEntryPoint: String? = null
    private var alternateRenderPass: Long = 0L
    private var alternateGraphicsPipeline: Long = 0L

    /** Non-zero when a lazy pipeline for a merged render pass (e.g. 1x Scene+UI) has been built. */
    internal val alternateGraphicsPipelineHandle: Long get() = alternateGraphicsPipeline

    private var screenWidth = 0f
    private var screenHeight = 0f

    private val descriptorSlotsByFrame = List(framesInFlight) {
        mutableListOf<TextureDescriptorSlot>()
    }
    private val textureDescriptorPools = mutableListOf<Long>()
    private var remainingInTexturePool = 0
    private val compositeModeScratch = IntArray(1)
    private val compositeModeBuffers = arrayOfNulls<UniformAllocation>(UiTargetCompositeMode.entries.size)

    private class UniformAllocation(
        val buffer: Long,
        val memory: Long,
        val mappedPtr: Long,
    )

    private class SizedFixedSlot(
        val descriptorPool: Long,
        val descriptorSet: Long,
        val uniform: UniformAllocation,
    )

    private class SizedFontKey(
        val font: UiFont,
        val width: Int,
        val height: Int,
    ) {
        override fun equals(other: Any?): Boolean =
            other is SizedFontKey && font === other.font && width == other.width && height == other.height

        override fun hashCode(): Int {
            var result = font.hashCode()
            result = 31 * result + width
            result = 31 * result + height
            return result
        }
    }

    private class TextureDescriptorSlot(
        val descriptorSet: Long,
    ) {
        var boundImageView: Long = 0L
        var boundSampler: Long = 0L
        var boundVersion: Long = 0L
        var boundDstImageView: Long = 0L
        var boundDstSampler: Long = 0L
        var boundScreenSizeKey: Long = 0L
        var boundModeOrdinal: Int = -1
        var uniformBound: Boolean = false
    }

    /** Descriptor set writes performed by [bindMaterial], for tests verifying steady-state caching. */
    internal var textureDescriptorWrites: Long = 0L
        private set

    /** One font's descriptor set: its atlas, and a uniform block of its own carrying its `fontInfo`. */
    private class FontSlot(
        val descriptorPool: Long,
        val descriptorSet: Long,
        val uniformBuffer: Long,
        val uniformMemory: Long,
        val uniformMappedPtr: Long,
        val fontInfo: Vec4,
    )

    /**
     * Every font drawn through this pipeline, by identity, built on its first draw and evicted by
     * [trimCaches] or [destroy].
     */
    private val fontSlots = HashMap<UiFont, FontSlot>()
    private val sizedFixedSlots = HashMap<Long, SizedFixedSlot>()
    private val sizedFontSlots = HashMap<SizedFontKey, FontSlot>()
    private val sizedUniformBuffers = HashMap<Long, UniformAllocation>()

    /** How many fonts this pipeline holds a descriptor set for. */
    internal val fontSlotCount: Int get() = fontSlots.size

    /** How many offscreen surface-size cache entries this pipeline holds. */
    internal val sizedCacheEntryCount: Int
        get() = sizedFixedSlots.size + sizedFontSlots.size + sizedUniformBuffers.size

    private var ownsRenderPass: Boolean = externalRenderPass == null

    init {
        require(framesInFlight > 0) { "framesInFlight must be positive." }
        try {
            renderPass = externalRenderPass ?: createRenderPass()
            descriptorSetLayout = createDescriptorSetLayout()
            createScreenSizeUniformBuffer()
            if (!targetComposite && !hasTexture) createFixedDescriptorSet()
            createGraphicsPipeline(vertShaderCode, fragShaderCode)
            if (!targetComposite) writeScreenSize(swapchainManager.extent.width.toFloat(), swapchainManager.extent.height.toFloat())
        } catch (e: Throwable) {
            destroy()
            throw e
        }
    }

    private fun createRenderPass(): Long = Vulkan.vkCreateRenderPass(
        device,
        VkRenderPassCreateInfo(
            pAttachments = arrayOf(
                VkAttachmentDescription(
                    format = swapchainManager.imageFormat,
                    loadOp = VkAttachmentLoadOp.LOAD,
                    initialLayout = VkImageLayout.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    finalLayout = VkImageLayout.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                ),
            ),
            pSubpasses = arrayOf(
                VkSubpassDescription(
                    pipelineBindPoint = VkPipelineBindPoint.VK_PIPELINE_BIND_POINT_GRAPHICS,
                    pColorAttachments = arrayOf(
                        VkAttachmentReference(
                            attachment = 0,
                            layout = VkImageLayout.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        ),
                    ),
                ),
            ),
            pDependencies = arrayOf(
                VkSubpassDependency(
                    srcSubpass = VK_SUBPASS_EXTERNAL,
                    dstSubpass = 0,
                    srcStageMask = VkPipelineStageFlagBits.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT.value,
                    srcAccessMask = VkAccessFlagBits.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT.value,
                    dstStageMask = VkPipelineStageFlagBits.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT.value,
                    dstAccessMask = VkAccessFlagBits.VK_ACCESS_COLOR_ATTACHMENT_READ_BIT.value or
                        VkAccessFlagBits.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT.value,
                ),
            ),
        ),
    )

    private fun createDescriptorSetLayout(): Long {
        val screenSizeStageFlags = VkShaderStageFlagBits.VERTEX.value or VkShaderStageFlagBits.FRAGMENT.value
        val bindings = if (targetComposite) {
            arrayOf(
                VkDescriptorSetLayoutBinding(
                    binding = 0,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 1,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 2,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 3,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 4,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
            )
        } else if (hasTexture) {
            arrayOf(
                VkDescriptorSetLayoutBinding(
                    binding = 0,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                    stageFlags = screenSizeStageFlags,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 1,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
                VkDescriptorSetLayoutBinding(
                    binding = 2,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
                    stageFlags = VkShaderStageFlagBits.FRAGMENT.value,
                ),
            )
        } else {
            arrayOf(
                VkDescriptorSetLayoutBinding(
                    binding = 0,
                    descriptorType = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                    stageFlags = screenSizeStageFlags,
                ),
            )
        }
        return VulkanDescriptors.vkCreateDescriptorSetLayout(
            device,
            VkDescriptorSetLayoutCreateInfo(pBindings = bindings),
        )
    }

    private fun createScreenSizeUniformBuffer() {
        val (buffer, memory, mappedPtr) = createUniformBuffer()
        screenSizeBuffer = buffer
        screenSizeBufferMemory = memory
        screenSizeMappedPtr = mappedPtr
    }

    /** A persistently mapped host-visible buffer sized for [UiUniformLayouts.Buffer], and its memory. */
    private fun createUniformBuffer(): Triple<Long, Long, Long> {
        val bufferSize = (UiUniformLayouts.Buffer.total * Float.SIZE_BYTES).toLong()
        val buffer = VulkanBuffers.vkCreateBuffer(
            device,
            VkBufferCreateInfo(size = bufferSize, usage = VkBufferUsageFlagBits.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT),
        )
        val requirements = VulkanBuffers.vkGetBufferMemoryRequirements(device, buffer)
        val memory = graphicsDevice.allocateHostVisibleBufferMemory(
            requirements,
            minRebarHeapBytes = SMALL_UBO_REBAR_MIN_HEAP_BYTES,
        )
        VulkanBuffers.vkBindBufferMemory(device, buffer, memory, 0)
        val mappedPtr = VulkanBuffers.vkMapMemory(device, memory, 0L, requirements.size)
        return Triple(buffer, memory, mappedPtr)
    }

    private fun createFixedDescriptorSet() {
        descriptorPool = VulkanDescriptors.vkCreateDescriptorPool(
            device,
            VkDescriptorPoolCreateInfo(
                maxSets = 1,
                pPoolSizes = arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, descriptorCount = 1),
                ),
            ),
        )
        descriptorSet = VulkanDescriptors.vkAllocateDescriptorSet(device, descriptorPool, descriptorSetLayout)
        writeUniformBinding(descriptorSet, screenSizeBuffer)
    }

    private fun writeUniformBinding(set: Long, buffer: Long) {
        VulkanDescriptors.vkUpdateDescriptorSetBuffer(
            device,
            set,
            0,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
            VkDescriptorBufferInfo(
                buffer = buffer,
                range = (UiUniformLayouts.Buffer.total * Float.SIZE_BYTES).toLong(),
            ),
        )
    }

    private fun writeImageBindings(set: Long, sampler: Long, imageView: Long) {
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            1,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
            VkDescriptorImageInfo(sampler = 0, imageView = imageView),
        )
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            2,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
            VkDescriptorImageInfo(sampler = sampler, imageView = 0),
        )
    }

    /**
     * Binds [font]'s descriptor set, which samples [atlas] with the font's own `fontInfo`, for the
     * draws that follow [bind]. The set and its uniform block are built the first time [font] is
     * drawn here; after that a font switch is one descriptor-set bind, never a pipeline rebuild.
     *
     * @param commandBuffer The command buffer being recorded.
     * @param font The font, by identity, whose atlas the next glyphs index.
     * @param atlas That font's uploaded atlas.
     */
    fun bindFontAtlas(commandBuffer: Long, font: UiFont, atlas: Texture) {
        check(kind.isGlyph) { "bindFontAtlas requires a glyph UiRenderPipeline." }
        val slot = fontSlots.getOrPut(font) { createFontSlot(atlas, uiFontInfo(font.samplingInfo)) }
        VulkanDescriptors.vkCmdBindDescriptorSet(commandBuffer, pipelineLayout, 0, slot.descriptorSet)
    }

    /**
     * Binds an immutable descriptor set + UBO for `(font, width, height)` so multiple inline
     * offscreen glyph passes at different sizes never overwrite each other's screen-size UBO.
     */
    internal fun bindFontAtlasForSurfaceSize(
        commandBuffer: Long,
        font: UiFont,
        atlas: Texture,
        width: Int,
        height: Int,
    ) {
        check(kind.isGlyph) { "bindFontAtlasForSurfaceSize requires a glyph UiRenderPipeline." }
        val key = SizedFontKey(font, width, height)
        val slot = sizedFontSlots.getOrPut(key) {
            createFontSlot(atlas, uiFontInfo(font.samplingInfo), width.toFloat(), height.toFloat())
        }
        VulkanDescriptors.vkCmdBindDescriptorSet(commandBuffer, pipelineLayout, 0, slot.descriptorSet)
    }

    /**
     * Binds this non-textured pipeline with an immutable UBO sized to `(width, height)` so
     * multiple inline offscreen quad passes at different sizes share one command buffer safely.
     */
    internal fun bindForSurfaceSize(commandBuffer: Long, width: Int, height: Int) {
        val key = packSurfaceSizeKey(width, height)
        val slot = sizedFixedSlots.getOrPut(key) { createSizedFixedSlot(width.toFloat(), height.toFloat()) }
        bind(commandBuffer, slot.descriptorSet)
    }

    private fun createSizedFixedSlot(width: Float, height: Float): SizedFixedSlot {
        val pool = VulkanDescriptors.vkCreateDescriptorPool(
            device,
            VkDescriptorPoolCreateInfo(
                maxSets = 1,
                pPoolSizes = arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, descriptorCount = 1),
                ),
            ),
        )
        val set = VulkanDescriptors.vkAllocateDescriptorSet(device, pool, descriptorSetLayout)
        val (buffer, memory, mappedPtr) = createUniformBuffer()
        writeUniformBinding(set, buffer)
        writeUniforms(mappedPtr, NO_FONT_INFO, width, height)
        return SizedFixedSlot(pool, set, UniformAllocation(buffer, memory, mappedPtr))
    }

    private fun sizedUniformBuffer(width: Int, height: Int): Long {
        val key = packSurfaceSizeKey(width, height)
        val allocation = sizedUniformBuffers.getOrPut(key) {
            val (buffer, memory, mappedPtr) = createUniformBuffer()
            writeUniforms(mappedPtr, NO_FONT_INFO, width.toFloat(), height.toFloat())
            UniformAllocation(buffer, memory, mappedPtr)
        }
        return allocation.buffer
    }

    private fun compositeModeBuffer(mode: UiTargetCompositeMode): Long {
        val existing = compositeModeBuffers[mode.ordinal]
        if (existing != null) return existing.buffer
        val (buffer, memory, mappedPtr) = createUniformBuffer()
        compositeModeScratch[0] = mode.ordinal
        VulkanBuffers.writeMappedMemoryInts(mappedPtr, 0L, compositeModeScratch, 0, 1)
        compositeModeBuffers[mode.ordinal] = UniformAllocation(buffer, memory, mappedPtr)
        return buffer
    }

    private fun createFontSlot(
        atlas: Texture,
        fontInfo: Vec4,
        width: Float = screenWidth,
        height: Float = screenHeight,
    ): FontSlot {
        val pool = VulkanDescriptors.vkCreateDescriptorPool(
            device,
            VkDescriptorPoolCreateInfo(
                maxSets = 1,
                pPoolSizes = arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, descriptorCount = 1),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, descriptorCount = 1),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER, descriptorCount = 1),
                ),
            ),
        )
        val set = VulkanDescriptors.vkAllocateDescriptorSet(device, pool, descriptorSetLayout)
        val (buffer, memory, mappedPtr) = createUniformBuffer()
        writeUniformBinding(set, buffer)
        writeImageBindings(set, atlas.sampler.handle, atlas.imageView.handle)
        writeUniforms(mappedPtr, fontInfo, width, height)
        return FontSlot(pool, set, buffer, memory, mappedPtr, fontInfo)
    }

    private fun descriptorSlot(frameIndex: Int, drawSlotIndex: Int): TextureDescriptorSlot {
        val slots = descriptorSlotsByFrame[frameIndex]
        while (slots.size <= drawSlotIndex) {
            slots.add(createDescriptorSlot())
        }
        return slots[drawSlotIndex]
    }

    private fun allocateFromTexturePool(): Long {
        if (remainingInTexturePool == 0) {
            val blockSets = if (targetComposite) COMPOSITE_POOL_BLOCK else TEXTURE_POOL_BLOCK
            val poolSizes = if (targetComposite) {
                arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, descriptorCount = 2 * blockSets),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER, descriptorCount = 2 * blockSets),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, descriptorCount = blockSets),
                )
            } else {
                arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, descriptorCount = blockSets),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, descriptorCount = blockSets),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER, descriptorCount = blockSets),
                )
            }
            val pool = VulkanDescriptors.vkCreateDescriptorPool(
                device,
                VkDescriptorPoolCreateInfo(maxSets = blockSets, pPoolSizes = poolSizes),
            )
            textureDescriptorPools.add(pool)
            remainingInTexturePool = blockSets
        }
        remainingInTexturePool -= 1
        return VulkanDescriptors.vkAllocateDescriptorSet(device, textureDescriptorPools.last(), descriptorSetLayout)
    }

    private fun createDescriptorSlot(): TextureDescriptorSlot {
        val set = allocateFromTexturePool()
        val slot = TextureDescriptorSlot(set)
        if (!targetComposite) {
            VulkanDescriptors.vkUpdateDescriptorSetBuffer(
                device,
                set,
                0,
                VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                VkDescriptorBufferInfo(
                    buffer = screenSizeBuffer,
                    range = (UiUniformLayouts.Buffer.total * Float.SIZE_BYTES).toLong(),
                ),
            )
            slot.uniformBound = true
        }
        return slot
    }

    /** Clears cached bindings referencing a destroyed [imageView] so handle reuse cannot alias a stale descriptor. */
    internal fun invalidateImageView(imageView: Long) {
        if (imageView == 0L) return
        for (frameSlots in descriptorSlotsByFrame) {
            for (slot in frameSlots) {
                if (slot.boundImageView == imageView) {
                    slot.boundImageView = 0L
                    slot.boundSampler = 0L
                    slot.boundVersion = 0L
                }
                if (slot.boundDstImageView == imageView) {
                    slot.boundDstImageView = 0L
                    slot.boundDstSampler = 0L
                }
            }
        }
    }

    /** Binds only this pipeline's `VkPipeline` handle, without touching descriptor sets. */
    internal fun bindPipelineOnly(commandBuffer: Long, targetRenderPass: Long = 0L) {
        VulkanCommands.vkCmdBindGraphicsPipeline(commandBuffer, pipelineHandleFor(targetRenderPass))
    }

    /**
     * Updates (when changed) and binds the texture descriptor set for `(frameIndex, drawSlotIndex)`
     * without rebinding the pipeline. When [version] is positive, matching `(version, imageView, sampler)`
     * skips redundant `vkUpdateDescriptorSetImage` writes while remaining immune to recycled native
     * Vulkan handles; passing `version <= 0L` always refreshes the descriptor.
     */
    @Suppress("LongParameterList")
    internal fun bindMaterialDescriptorOnly(
        commandBuffer: Long,
        frameIndex: Int,
        drawSlotIndex: Int,
        sampler: Long,
        imageView: Long,
        version: Long = 0L,
        surfaceWidth: Int = 0,
        surfaceHeight: Int = 0,
    ) {
        val slot = descriptorSlot(frameIndex, drawSlotIndex)
        if (surfaceWidth > 0 && surfaceHeight > 0) {
            val sizeKey = packSurfaceSizeKey(surfaceWidth, surfaceHeight)
            if (slot.boundScreenSizeKey != sizeKey) {
                writeUniformBinding(slot.descriptorSet, sizedUniformBuffer(surfaceWidth, surfaceHeight))
                slot.boundScreenSizeKey = sizeKey
            }
        }
        val cached = version > 0L &&
            slot.boundVersion == version &&
            slot.boundImageView == imageView &&
            slot.boundSampler == sampler
        if (!cached) {
            VulkanDescriptors.vkUpdateDescriptorSetImage(
                device,
                slot.descriptorSet,
                1,
                VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
                VkDescriptorImageInfo(
                    sampler = 0,
                    imageView = imageView,
                ),
            )
            VulkanDescriptors.vkUpdateDescriptorSetImage(
                device,
                slot.descriptorSet,
                2,
                VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
                VkDescriptorImageInfo(
                    sampler = sampler,
                    imageView = 0,
                ),
            )
            slot.boundImageView = imageView
            slot.boundSampler = sampler
            slot.boundVersion = version
            textureDescriptorWrites += 1
        }
        VulkanDescriptors.vkCmdBindDescriptorSet(commandBuffer, pipelineLayout, 0, slot.descriptorSet)
    }

    /**
     * Points one draw slot's descriptor set at the given image and sampler, then binds this
     * pipeline and that set.
     *
     * @param commandBuffer The command buffer being recorded.
     * @param frameIndex The frame slot, so frames in flight never share a descriptor set.
     * @param drawSlotIndex The per-frame draw slot, so several textured draws in one frame keep
     * separate descriptors. Slots are created on first use.
     * @param sampler The sampler to read the image with.
     * @param imageView The image view to draw.
     */
    fun bindMaterial(commandBuffer: Long, frameIndex: Int, drawSlotIndex: Int, sampler: Long, imageView: Long) =
        bindMaterial(commandBuffer, frameIndex, drawSlotIndex, sampler, imageView, version = 0L)

    /**
     * Binds [sampler]/[imageView] using a monotonic [version] tag from [GraphicsDevice] so steady-state
     * UI texture slots skip redundant `vkUpdateDescriptorSetImage` JNI/driver writes while remaining
     * immune to recycled native Vulkan handles. Passing `version <= 0L` always refreshes the descriptor.
     */
    @Suppress("LongParameterList")
    internal fun bindMaterial(
        commandBuffer: Long,
        frameIndex: Int,
        drawSlotIndex: Int,
        sampler: Long,
        imageView: Long,
        version: Long,
    ) {
        bindPipelineOnly(commandBuffer)
        bindMaterialDescriptorOnly(commandBuffer, frameIndex, drawSlotIndex, sampler, imageView, version)
    }

    /**
     * Same as the indexed overload, using frame slot 0 and draw slot 0.
     *
     * @param commandBuffer The command buffer being recorded.
     * @param sampler The sampler to read the image with.
     * @param imageView The image view to draw.
     */
    fun bindMaterial(commandBuffer: Long, sampler: Long, imageView: Long) =
        bindMaterial(commandBuffer, frameIndex = 0, drawSlotIndex = 0, sampler = sampler, imageView = imageView)

    /** Binds the two sampled inputs and mode uniform for a target composite. */
    fun bindTargetComposite(
        commandBuffer: Long,
        frameIndex: Int,
        sourceSampler: Long,
        sourceImageView: Long,
        destinationSampler: Long,
        destinationImageView: Long,
        mode: UiTargetCompositeMode,
    ) = bindTargetComposite(
        commandBuffer = commandBuffer,
        frameIndex = frameIndex,
        drawSlotIndex = 0,
        sourceSampler = sourceSampler,
        sourceImageView = sourceImageView,
        destinationSampler = destinationSampler,
        destinationImageView = destinationImageView,
        mode = mode,
    )

    internal fun bindTargetComposite(
        commandBuffer: Long,
        frameIndex: Int,
        drawSlotIndex: Int,
        sourceSampler: Long,
        sourceImageView: Long,
        destinationSampler: Long,
        destinationImageView: Long,
        mode: UiTargetCompositeMode,
    ) {
        check(targetComposite) { "bindTargetComposite requires a target-composite UiRenderPipeline." }
        val slot = descriptorSlot(frameIndex, drawSlotIndex)
        updateTargetCompositeDescriptors(slot, sourceSampler, sourceImageView, destinationSampler, destinationImageView)
        if (slot.boundModeOrdinal != mode.ordinal) {
            VulkanDescriptors.vkUpdateDescriptorSetBuffer(
                device,
                slot.descriptorSet,
                4,
                VkDescriptorType.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,
                VkDescriptorBufferInfo(
                    buffer = compositeModeBuffer(mode),
                    range = (UiUniformLayouts.Buffer.total * Float.SIZE_BYTES).toLong(),
                ),
            )
            slot.boundModeOrdinal = mode.ordinal
            slot.uniformBound = true
        }
        bind(commandBuffer, slot.descriptorSet)
    }

    private fun updateTargetCompositeDescriptors(
        slot: TextureDescriptorSlot,
        sourceSampler: Long,
        sourceImageView: Long,
        destinationSampler: Long,
        destinationImageView: Long,
    ) {
        if (slot.boundImageView != sourceImageView) {
            writeSampledImage(slot.descriptorSet, 0, sourceImageView)
            slot.boundImageView = sourceImageView
        }
        if (slot.boundSampler != sourceSampler) {
            writeSampler(slot.descriptorSet, 1, sourceSampler)
            slot.boundSampler = sourceSampler
        }
        if (slot.boundDstImageView != destinationImageView) {
            writeSampledImage(slot.descriptorSet, 2, destinationImageView)
            slot.boundDstImageView = destinationImageView
        }
        if (slot.boundDstSampler != destinationSampler) {
            writeSampler(slot.descriptorSet, 3, destinationSampler)
            slot.boundDstSampler = destinationSampler
        }
    }

    private fun writeSampledImage(set: Long, binding: Int, imageView: Long) {
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            binding,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
            VkDescriptorImageInfo(sampler = 0, imageView = imageView),
        )
    }

    private fun writeSampler(set: Long, binding: Int, sampler: Long) {
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            binding,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
            VkDescriptorImageInfo(sampler = sampler, imageView = 0),
        )
    }

    /**
     * Points frame slot [frameIndex]'s first descriptor set at [texture]'s image and sampler
     * without binding anything.
     *
     * @param texture The texture to draw.
     * @param frameIndex The frame slot whose descriptor set to update.
     * @return The updated descriptor set, to pass to [bind].
     */
    fun prepareDescriptorSet(texture: Texture, frameIndex: Int = 0): Long {
        val slot = descriptorSlot(frameIndex, 0)
        slot.boundVersion = 0L
        slot.boundImageView = 0L
        slot.boundSampler = 0L
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            slot.descriptorSet,
            1,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
            VkDescriptorImageInfo(
                sampler = 0,
                imageView = texture.imageView.handle,
            ),
        )
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            slot.descriptorSet,
            2,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
            VkDescriptorImageInfo(
                sampler = texture.sampler.handle,
                imageView = 0,
            ),
        )
        return slot.descriptorSet
    }

    /**
     * Updates the screen-to-NDC scale in the UI uniform buffer. Call whenever the target the UI
     * draws into changes size.
     *
     * @param width Target width in pixels.
     * @param height Target height in pixels.
     */
    fun writeScreenSize(width: Float, height: Float) {
        screenWidth = width
        screenHeight = height
        writeUiUniforms()
    }

    private fun writeUiUniforms() {
        writeUniforms(screenSizeMappedPtr, NO_FONT_INFO)
        for (slot in fontSlots.values) writeUniforms(slot.uniformMappedPtr, slot.fontInfo)
    }

    /** Writes a whole UI block from offset zero into persistently mapped memory. */
    private fun writeUniforms(
        mappedPtr: Long,
        fontInfo: Vec4,
        width: Float = screenWidth,
        height: Float = screenHeight,
    ) {
        val floats = uiUniformFloats(screenToNdc = Vec4(2f / width, 2f / height, -1f, -1f), fontInfo = fontInfo)
        VulkanBuffers.writeMappedMemoryFloats(mappedPtr, 0L, floats)
    }

    private fun createGraphicsPipeline(vertShaderCode: ByteArray, fragShaderCode: ByteArray) {
        val fragShaderModule = createShaderModule(device, fragShaderCode.toShaderIntArray())
        val vertShaderModule = createShaderModule(device, vertShaderCode.toShaderIntArray())

        val shaderStages = arrayOf(
            VkPipelineShaderStageCreateInfo(stage = VkShaderStageFlagBits.FRAGMENT, module = fragShaderModule, pName = fragmentEntryPoint),
            VkPipelineShaderStageCreateInfo(stage = VkShaderStageFlagBits.VERTEX, module = vertShaderModule, pName = vertexEntryPoint),
        )

        val vertexAttributes = if (targetComposite) {
            emptyArray()
        } else {
            kind.vertexFormat.entries.map { entry ->
                VkVertexInputAttributeDescription(
                    location = entry.attribute.location,
                    binding = 0,
                    format = entry.attribute.format.toVkFormat(),
                    offset = entry.offsetBytes,
                )
            }.toTypedArray()
        }

        val vertexInputInfo = arrayOf(
            VkPipelineVertexInputStateCreateInfo(
                pVertexBindingDescriptions = if (targetComposite) {
                    emptyArray()
                } else {
                    arrayOf(
                        VkVertexInputBindingDescription(
                            binding = 0,
                            stride = kind.vertexFormat.strideBytes,
                            inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_VERTEX,
                        ),
                    )
                },
                pVertexAttributeDescriptions = vertexAttributes,
            ),
        )

        val inputAssembly = arrayOf(
            VkPipelineInputAssemblyStateCreateInfo(
                topology = VkPrimitiveTopology.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                primitiveRestartEnable = false,
            ),
        )

        val viewportState = arrayOf(
            VkPipelineViewportStateCreateInfo(
                pViewports = arrayOf(
                    VkViewport(
                        width = swapchainManager.extent.width.toFloat(),
                        height = swapchainManager.extent.height.toFloat(),
                    ),
                ),
                pScissors = arrayOf(VkRect2D(extent = swapchainManager.extent)),
            ),
        )

        val rasterizer = arrayOf(
            VkPipelineRasterizationStateCreateInfo(
                depthClampEnable = false,
                rasterizerDiscardEnable = false,
                polygonMode = VkPolygonMode.VK_POLYGON_MODE_FILL,
                lineWidth = 1.0f,
                cullMode = VkCullModeFlagBits.VK_CULL_MODE_NONE.value,
                frontFace = VkFrontFace.VK_FRONT_FACE_CLOCKWISE,
                depthBiasEnable = false,
            ),
        )

        val multisampling = arrayOf(
            VkPipelineMultisampleStateCreateInfo(
                sampleShadingEnable = false,
                rasterizationSamples = VkSampleCountFlagBits.VK_SAMPLE_COUNT_1_BIT,
            ),
        )

        val colorBlendAttachment = arrayOf(
            VkPipelineColorBlendAttachmentState(
                colorWriteMask = VkColorComponentFlagBits.VK_COLOR_COMPONENT_R_BIT.value or
                    VkColorComponentFlagBits.VK_COLOR_COMPONENT_G_BIT.value or
                    VkColorComponentFlagBits.VK_COLOR_COMPONENT_B_BIT.value or
                    VkColorComponentFlagBits.VK_COLOR_COMPONENT_A_BIT.value,
                blendEnable = !targetComposite,
                srcColorBlendFactor = when (blendMode) {
                    BlendMode.SourceOver, BlendMode.Plus -> if (premultiplied) VkBlendFactor.VK_BLEND_FACTOR_ONE else VkBlendFactor.VK_BLEND_FACTOR_SRC_ALPHA
                    BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                },
                dstColorBlendFactor = when (blendMode) {
                    BlendMode.SourceOver -> VkBlendFactor.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                    BlendMode.Plus -> VkBlendFactor.VK_BLEND_FACTOR_ONE
                    BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                },
                colorBlendOp = com.awakekt.awake.vulkan.enums.VkBlendOp.VK_BLEND_OP_ADD,
                // Colour is straight-alpha source-over, but alpha itself must use the source
                // value directly. SRC_ALPHA here squared a 0.5 graphics layer into 0.25.
                srcAlphaBlendFactor = VkBlendFactor.VK_BLEND_FACTOR_ONE,
                dstAlphaBlendFactor = when (blendMode) {
                    BlendMode.SourceOver -> VkBlendFactor.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                    BlendMode.Plus -> VkBlendFactor.VK_BLEND_FACTOR_ONE
                    BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                },
                alphaBlendOp = com.awakekt.awake.vulkan.enums.VkBlendOp.VK_BLEND_OP_ADD,
            ),
        )

        val colorBlending = arrayOf(
            VkPipelineColorBlendStateCreateInfo(
                logicOpEnable = false,
                pAttachments = colorBlendAttachment,
            ),
        )

        val dynamicStates = arrayOf(
            VkDynamicState.VK_DYNAMIC_STATE_VIEWPORT,
            VkDynamicState.VK_DYNAMIC_STATE_SCISSOR,
        )
        val dynamicStateInfo = arrayOf(VkPipelineDynamicStateCreateInfo(pDynamicStates = dynamicStates))

        val depthStencil = arrayOf(
            VkPipelineDepthStencilStateCreateInfo(
                depthTestEnable = false,
                depthWriteEnable = false,
                depthCompareOp = VkCompareOp.VK_COMPARE_OP_NEVER,
                depthBoundsTestEnable = false,
                stencilTestEnable = false,
            ),
        )

        val pipelineLayoutInfo = VkPipelineLayoutCreateInfo(
            pSetLayouts = arrayOf(descriptorSetLayout),
            pPushConstantRanges = arrayOf(),
        )
        pipelineLayout = Vulkan.vkCreatePipelineLayout(device, pipelineLayoutInfo)
        val sharedCache = graphicsDevice.sharedPipelineCache
        if (sharedCache != 0L) {
            pipelineCache = sharedCache
            ownsPipelineCache = false
        } else {
            pipelineCache = Vulkan.vkCreatePipelineCache(device, VkPipelineCacheCreateInfo())
            ownsPipelineCache = true
        }

        val pipelineInfo = arrayOf(
            VkGraphicsPipelineCreateInfo(
                pStages = shaderStages,
                pVertexInputState = vertexInputInfo,
                pInputAssemblyState = inputAssembly,
                pViewportState = viewportState,
                pRasterizationState = rasterizer,
                pMultisampleState = multisampling,
                pColorBlendState = colorBlending,
                pDynamicState = dynamicStateInfo,
                pDepthStencilState = depthStencil,
                layout = pipelineLayout,
                renderPass = renderPass,
                subpass = 0,
            ),
        )

        graphicsPipeline = Vulkan.vkCreateGraphicsPipelines(device, pipelineCache, pipelineInfo)
        Vulkan.vkDestroyShaderModule(device, fragShaderModule)
        Vulkan.vkDestroyShaderModule(device, vertShaderModule)
    }

    @Suppress("LongMethod")
    internal fun buildPipeline(
        shaders: ShaderPair,
        vertexEntryPoint: String = this.vertexEntryPoint,
        fragmentEntryPoint: String = this.fragmentEntryPoint,
        targetRenderPass: Long = renderPass,
    ): Long {
        if (targetRenderPass == renderPass) {
            pendingShaders = shaders
            pendingVertexEntryPoint = vertexEntryPoint
            pendingFragmentEntryPoint = fragmentEntryPoint
        }
        val fragShaderModule = createShaderModule(device, shaders.fragment.toShaderIntArray())
        val vertShaderModule = createShaderModule(device, shaders.vertex.toShaderIntArray())
        try {
            val shaderStages = arrayOf(
                VkPipelineShaderStageCreateInfo(stage = VkShaderStageFlagBits.FRAGMENT, module = fragShaderModule, pName = fragmentEntryPoint),
                VkPipelineShaderStageCreateInfo(stage = VkShaderStageFlagBits.VERTEX, module = vertShaderModule, pName = vertexEntryPoint),
            )

            val vertexAttributes = if (targetComposite) {
                emptyArray()
            } else {
                kind.vertexFormat.entries.map { entry ->
                    VkVertexInputAttributeDescription(
                        location = entry.attribute.location,
                        binding = 0,
                        format = entry.attribute.format.toVkFormat(),
                        offset = entry.offsetBytes,
                    )
                }.toTypedArray()
            }

            val vertexInputInfo = arrayOf(
                VkPipelineVertexInputStateCreateInfo(
                    pVertexBindingDescriptions = if (targetComposite) {
                        emptyArray()
                    } else {
                        arrayOf(
                            VkVertexInputBindingDescription(
                                binding = 0,
                                stride = kind.vertexFormat.strideBytes,
                                inputRate = VkVertexInputRate.VK_VERTEX_INPUT_RATE_VERTEX,
                            ),
                        )
                    },
                    pVertexAttributeDescriptions = vertexAttributes,
                ),
            )

            val inputAssembly = arrayOf(
                VkPipelineInputAssemblyStateCreateInfo(
                    topology = VkPrimitiveTopology.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                    primitiveRestartEnable = false,
                ),
            )

            val viewportState = arrayOf(
                VkPipelineViewportStateCreateInfo(
                    pViewports = arrayOf(
                        VkViewport(
                            width = swapchainManager.extent.width.toFloat(),
                            height = swapchainManager.extent.height.toFloat(),
                        ),
                    ),
                    pScissors = arrayOf(VkRect2D(extent = swapchainManager.extent)),
                ),
            )

            val rasterizer = arrayOf(
                VkPipelineRasterizationStateCreateInfo(
                    depthClampEnable = false,
                    rasterizerDiscardEnable = false,
                    polygonMode = VkPolygonMode.VK_POLYGON_MODE_FILL,
                    lineWidth = 1.0f,
                    cullMode = VkCullModeFlagBits.VK_CULL_MODE_NONE.value,
                    frontFace = VkFrontFace.VK_FRONT_FACE_CLOCKWISE,
                    depthBiasEnable = false,
                ),
            )

            val multisampling = arrayOf(
                VkPipelineMultisampleStateCreateInfo(
                    sampleShadingEnable = false,
                    rasterizationSamples = VkSampleCountFlagBits.VK_SAMPLE_COUNT_1_BIT,
                ),
            )

            val colorBlendAttachment = arrayOf(
                VkPipelineColorBlendAttachmentState(
                    colorWriteMask = VkColorComponentFlagBits.VK_COLOR_COMPONENT_R_BIT.value or
                        VkColorComponentFlagBits.VK_COLOR_COMPONENT_G_BIT.value or
                        VkColorComponentFlagBits.VK_COLOR_COMPONENT_B_BIT.value or
                        VkColorComponentFlagBits.VK_COLOR_COMPONENT_A_BIT.value,
                    blendEnable = !targetComposite,
                    srcColorBlendFactor = when (blendMode) {
                        BlendMode.SourceOver, BlendMode.Plus -> if (premultiplied) VkBlendFactor.VK_BLEND_FACTOR_ONE else VkBlendFactor.VK_BLEND_FACTOR_SRC_ALPHA
                        BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                    },
                    dstColorBlendFactor = when (blendMode) {
                        BlendMode.SourceOver -> VkBlendFactor.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                        BlendMode.Plus -> VkBlendFactor.VK_BLEND_FACTOR_ONE
                        BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                    },
                    colorBlendOp = com.awakekt.awake.vulkan.enums.VkBlendOp.VK_BLEND_OP_ADD,
                    srcAlphaBlendFactor = VkBlendFactor.VK_BLEND_FACTOR_ONE,
                    dstAlphaBlendFactor = when (blendMode) {
                        BlendMode.SourceOver -> VkBlendFactor.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA
                        BlendMode.Plus -> VkBlendFactor.VK_BLEND_FACTOR_ONE
                        BlendMode.Screen, BlendMode.Overlay -> error("$blendMode requires a sampled target composite pass.")
                    },
                    alphaBlendOp = com.awakekt.awake.vulkan.enums.VkBlendOp.VK_BLEND_OP_ADD,
                ),
            )

            val colorBlending = arrayOf(
                VkPipelineColorBlendStateCreateInfo(
                    logicOpEnable = false,
                    pAttachments = colorBlendAttachment,
                ),
            )

            val dynamicStates = arrayOf(
                VkDynamicState.VK_DYNAMIC_STATE_VIEWPORT,
                VkDynamicState.VK_DYNAMIC_STATE_SCISSOR,
            )
            val dynamicStateInfo = arrayOf(VkPipelineDynamicStateCreateInfo(pDynamicStates = dynamicStates))

            val depthStencil = arrayOf(
                VkPipelineDepthStencilStateCreateInfo(
                    depthTestEnable = false,
                    depthWriteEnable = false,
                    depthCompareOp = VkCompareOp.VK_COMPARE_OP_NEVER,
                    depthBoundsTestEnable = false,
                    stencilTestEnable = false,
                ),
            )

            val pipelineInfo = arrayOf(
                VkGraphicsPipelineCreateInfo(
                    pStages = shaderStages,
                    pVertexInputState = vertexInputInfo,
                    pInputAssemblyState = inputAssembly,
                    pViewportState = viewportState,
                    pRasterizationState = rasterizer,
                    pMultisampleState = multisampling,
                    pColorBlendState = colorBlending,
                    pDynamicState = dynamicStateInfo,
                    pDepthStencilState = depthStencil,
                    layout = pipelineLayout,
                    renderPass = targetRenderPass,
                    subpass = 0,
                ),
            )

            return Vulkan.vkCreateGraphicsPipelines(device, pipelineCache, pipelineInfo)[0]
        } finally {
            Vulkan.vkDestroyShaderModule(device, fragShaderModule)
            Vulkan.vkDestroyShaderModule(device, vertShaderModule)
        }
    }

    /**
     * Returns a `VkPipeline` sharing this pipeline's layout, descriptors, and shaders, compatible
     * with [targetRenderPass] (such as the 1x Scene-to-present pass when Scene + UI merge into one
     * render pass). Built lazily on first use and cached until [swapIn], [invalidateAlternatePipeline],
     * or [destroy].
     */
    internal fun pipelineHandleFor(targetRenderPass: Long): Long = when {
        targetRenderPass == 0L || targetRenderPass == renderPass -> graphicsPipeline[0]
        alternateRenderPass == targetRenderPass && alternateGraphicsPipeline != 0L -> alternateGraphicsPipeline
        else -> {
            invalidateAlternatePipeline()
            alternateRenderPass = targetRenderPass
            alternateGraphicsPipeline = buildPipeline(
                shaders = ShaderPair(currentVertShaderCode, currentFragShaderCode),
                vertexEntryPoint = currentVertexEntryPoint,
                fragmentEntryPoint = currentFragmentEntryPoint,
                targetRenderPass = targetRenderPass,
            )
            alternateGraphicsPipeline
        }
    }

    /** Destroys the cached alternate-render-pass pipeline; call only when no in-flight frame uses it. */
    internal fun invalidateAlternatePipeline() {
        if (alternateGraphicsPipeline != 0L) {
            Vulkan.vkDestroyPipeline(device, alternateGraphicsPipeline)
            alternateGraphicsPipeline = 0L
        }
        alternateRenderPass = 0L
    }

    internal fun swapIn(newPipeline: Long) {
        if (graphicsPipeline.isNotEmpty() && graphicsPipeline[0] != 0L) {
            Vulkan.vkDestroyPipeline(device, graphicsPipeline[0])
        }
        graphicsPipeline = longArrayOf(newPipeline)
        pendingShaders?.let { shaders ->
            currentVertShaderCode = shaders.vertex
            currentFragShaderCode = shaders.fragment
            pendingVertexEntryPoint?.let { currentVertexEntryPoint = it }
            pendingFragmentEntryPoint?.let { currentFragmentEntryPoint = it }
        }
        clearPendingShaders()
        invalidateAlternatePipeline()
    }

    internal fun destroyPipeline(handle: Long) {
        clearPendingShaders()
        Vulkan.vkDestroyPipeline(device, handle)
    }

    private fun clearPendingShaders() {
        pendingShaders = null
        pendingVertexEntryPoint = null
        pendingFragmentEntryPoint = null
    }

    /**
     * Binds the pipeline and a descriptor set at set 0, when there is one to bind.
     *
     * @param commandBuffer The command buffer being recorded.
     * @param customDescriptorSet The set to bind, such as one from [prepareDescriptorSet], or
     * `null` for this pipeline's fixed set.
     */
    fun bind(commandBuffer: Long, customDescriptorSet: Long? = null) {
        bindForRenderPass(commandBuffer, targetRenderPass = 0L, customDescriptorSet = customDescriptorSet)
    }

    internal fun bindForRenderPass(
        commandBuffer: Long,
        targetRenderPass: Long,
        customDescriptorSet: Long? = null,
    ) {
        VulkanCommands.vkCmdBindGraphicsPipeline(commandBuffer, pipelineHandleFor(targetRenderPass))
        val setToBind = customDescriptorSet ?: descriptorSet
        if (setToBind != 0L) {
            VulkanDescriptors.vkCmdBindDescriptorSet(
                commandBuffer,
                pipelineLayout,
                0,
                setToBind,
            )
        }
    }

    /**
     * Destroys the descriptor pools and layout, the uniform buffer, the pipeline, its layout and
     * cache, and the render pass if this pipeline created it. Safe to call on a partly built
     * pipeline.
     */
    fun destroy() {
        destroyFontSlotMap(fontSlots)
        destroySizedUniformCaches()
        descriptorSlotsByFrame.forEach { it.clear() }
        textureDescriptorPools.forEach { pool ->
            VulkanDescriptors.vkDestroyDescriptorPool(device, pool)
        }
        textureDescriptorPools.clear()
        remainingInTexturePool = 0
        if (descriptorPool != 0L) {
            VulkanDescriptors.vkDestroyDescriptorPool(device, descriptorPool)
            descriptorPool = 0
        }
        if (descriptorSetLayout != 0L) {
            VulkanDescriptors.vkDestroyDescriptorSetLayout(device, descriptorSetLayout)
            descriptorSetLayout = 0
        }
        if (screenSizeBuffer != 0L) {
            VulkanBuffers.vkDestroyBuffer(device, screenSizeBuffer)
            if (screenSizeMappedPtr != 0L) {
                VulkanBuffers.vkUnmapMemory(device, screenSizeBufferMemory)
                screenSizeMappedPtr = 0
            }
            VulkanBuffers.vkFreeMemory(device, screenSizeBufferMemory)
            screenSizeBuffer = 0
            screenSizeBufferMemory = 0
        }
        invalidateAlternatePipeline()
        graphicsPipeline.forEach { pipeline ->
            Vulkan.vkDestroyPipeline(device, pipeline)
        }
        graphicsPipeline = longArrayOf()
        if (pipelineLayout != 0L) {
            Vulkan.vkDestroyPipelineLayout(device, pipelineLayout)
            pipelineLayout = 0
        }
        if (pipelineCache != 0L) {
            if (ownsPipelineCache) {
                Vulkan.vkDestroyPipelineCache(device, pipelineCache)
            }
            pipelineCache = 0
        }
        if (ownsRenderPass && renderPass != 0L) {
            Vulkan.vkDestroyRenderPass(device, renderPass)
            renderPass = 0
        }
    }

    /**
     * Releases cached font descriptor slots not in [keepFonts] and clears transient offscreen
     * surface-size caches. Caller must ensure no in-flight command buffer references these slots.
     */
    internal fun trimCaches(keepFonts: Set<UiFont> = emptySet()) {
        val iterator = fontSlots.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in keepFonts) {
                destroyFontSlot(entry.value)
                iterator.remove()
            }
        }
        destroyFontSlotMap(sizedFontSlots)
        sizedFixedSlots.values.forEach { slot ->
            VulkanDescriptors.vkDestroyDescriptorPool(device, slot.descriptorPool)
            destroyUniformAllocation(slot.uniform)
        }
        sizedFixedSlots.clear()
        sizedUniformBuffers.values.forEach(::destroyUniformAllocation)
        sizedUniformBuffers.clear()
    }

    private fun destroyFontSlot(slot: FontSlot) {
        VulkanDescriptors.vkDestroyDescriptorPool(device, slot.descriptorPool)
        VulkanBuffers.vkDestroyBuffer(device, slot.uniformBuffer)
        VulkanBuffers.vkUnmapMemory(device, slot.uniformMemory)
        VulkanBuffers.vkFreeMemory(device, slot.uniformMemory)
    }

    private fun destroyFontSlotMap(slots: MutableMap<*, FontSlot>) {
        slots.values.forEach(::destroyFontSlot)
        slots.clear()
    }

    private fun destroySizedUniformCaches() {
        destroyFontSlotMap(sizedFontSlots)
        sizedFixedSlots.values.forEach { slot ->
            VulkanDescriptors.vkDestroyDescriptorPool(device, slot.descriptorPool)
            destroyUniformAllocation(slot.uniform)
        }
        sizedFixedSlots.clear()
        sizedUniformBuffers.values.forEach(::destroyUniformAllocation)
        sizedUniformBuffers.clear()
        for (i in compositeModeBuffers.indices) {
            compositeModeBuffers[i]?.let(::destroyUniformAllocation)
            compositeModeBuffers[i] = null
        }
    }

    private fun destroyUniformAllocation(allocation: UniformAllocation) {
        VulkanBuffers.vkDestroyBuffer(device, allocation.buffer)
        if (allocation.mappedPtr != 0L) VulkanBuffers.vkUnmapMemory(device, allocation.memory)
        VulkanBuffers.vkFreeMemory(device, allocation.memory)
    }

    /** Declares nothing; kept only so the class has a companion. */
    companion object
}

private fun packSurfaceSizeKey(width: Int, height: Int): Long =
    (width.toLong() shl 32) or (height.toLong() and 0xFFFF_FFFFL)

/** The `fontInfo` lanes of a uniform block no glyph reads. */
private val NO_FONT_INFO = Vec4(0f, 0f, 0f, 0f)
private const val TEXTURE_POOL_BLOCK = 64
private const val COMPOSITE_POOL_BLOCK = 16
