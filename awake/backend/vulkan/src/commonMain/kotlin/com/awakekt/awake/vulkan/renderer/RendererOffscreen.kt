/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.render.capture.FramebufferAttachment
import com.awakekt.awake.render.capture.FramebufferAttachmentData
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.vulkan.Vulkan
import com.awakekt.awake.vulkan.device.allocateReadbackStagingMemory
import com.awakekt.awake.vulkan.enums.VkImageLayout
import com.awakekt.awake.vulkan.enums.flags.VkMemoryPropertyFlagBits
import com.awakekt.awake.vulkan.gen.VulkanBuffers
import com.awakekt.awake.vulkan.gen.VulkanImages
import com.awakekt.awake.vulkan.material.Material
import com.awakekt.awake.vulkan.material.PbrImageViews
import com.awakekt.awake.vulkan.mesh.Mesh
import com.awakekt.awake.vulkan.models.info.VkBufferCreateInfo
import com.awakekt.awake.vulkan.models.info.VkBufferImageCopy
import com.awakekt.awake.vulkan.models.info.VkBufferUsageFlagBits
import com.awakekt.awake.vulkan.models.info.VkImageLayout2
import com.awakekt.awake.vulkan.models.info.VkMemoryAllocateInfo
import com.awakekt.awake.vulkan.texture.OffscreenRenderTarget
import com.awakekt.awake.vulkan.texture.Texture
import com.awakekt.awake.render.material.Material as RenderMaterial
import com.awakekt.awake.render.mesh.Mesh as RenderMesh

internal fun Renderer.performCreateMesh(geometry: MeshGeometry): RenderMesh =
    trackMesh(
        Mesh(
            graphicsDevice,
            transferContext::runOneTimeCommands,
            geometry.vertices,
            geometry.indices,
            geometry.format,
            geometry.bounds,
        ),
    )

internal fun Renderer.performCreateMaterial(
    texture: TextureAsset?,
    renderTarget: RenderTarget?,
    uniformFloatCount: Int,
    pbrTextures: PbrTextureSet?,
): RenderMaterial {
    require(texture == null || renderTarget == null) { "Pass at most one of texture/renderTarget." }
    val material = Material.createSharedLayout(graphicsDevice, uniformFloatCount)
    material.pbrChannelMask = PbrChannelMask.from(pbrTextures)
    val ownedTextures = ArrayList<Texture>(MAX_MATERIAL_TEXTURES)
    val pbrViews = pbrImageViews(pbrTextures, ownedTextures)
    if (renderTarget != null) {
        val offscreen = renderTarget as OffscreenRenderTarget
        material.createResourcesFromRenderTarget(
            offscreen.sampler,
            offscreen.colorImageView,
            pbrViews,
        )
    } else {
        val base = uploadTexture(texture ?: Renderer.PLACEHOLDER_TEXTURE)
        ownedTextures.add(base)
        material.createResources(base, pbrViews)
    }
    val release = if (ownedTextures.isNotEmpty()) {
        { ownedTextures.forEach(textureResources::release) }
    } else {
        null
    }
    return trackMaterial(material, release)
}

private const val MAX_MATERIAL_TEXTURES = 5

internal fun Renderer.uploadTexture(asset: TextureAsset): Texture =
    Texture.skippingMips(graphicsDevice, transferContext::runOneTimeCommands, asset).let(textureResources::register)

/**
 * The frame the on-screen path just drew, when there is no screen.
 *
 * `readPixels` reads a `RenderTarget`, which is the OFFSCREEN path -- a different recording than
 * `draw` produces. This reads what `draw` itself wrote, so a test can check the frame an app
 * actually presents rather than a second rendering of the same scene.
 *
 * Waits on every in-flight fence first: the frame whose image this is may still be executing.
 */
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
suspend fun Renderer.readPresentedPixels(): TextureAsset = performReadPresentedPixels()

internal suspend fun Renderer.performReadPresentedPixels(): TextureAsset {
    require(swapchainManager.isHeadlessPresentable) {
        "readPresentedPixels reads a headless stand-in image; this renderer presents to a surface."
    }
    Vulkan.vkWaitForFences(device, swapchainManager.inFlightFences, true, Long.MAX_VALUE)
    val width = swapchainManager.extent.width
    val height = swapchainManager.extent.height
    return readImageBytes(swapchainManager.headlessImages[swapchainManager.lastHeadlessImage], width, height)
}

internal fun Renderer.performCreateRenderTarget(width: Int, height: Int): RenderTarget {
    lateinit var target: OffscreenRenderTarget
    target = OffscreenRenderTarget(
        graphicsDevice,
        renderPipeline.renderPass,
        width,
        height,
        swapchainManager.imageFormat.value,
        sampleCount = renderPipeline.multisample.count,
        onDestroy = {
            flushPendingOffscreenUiPassesIfReferencing(target)
            createdRenderTargets.remove(target)
            mainDepthDescriptorCache?.retire(target.depthImageView)
            dropStagedUiSampling(target)
            bufferPools.releaseUiSlots(target)
        },
    )
    target.sampleableDepth = sceneDepthTarget != null && renderPipeline.multisample.count == 1
    createdRenderTargets += target
    return target
}

internal suspend fun Renderer.performReadPixels(target: RenderTarget): TextureAsset {
    flushPendingOffscreenUiPassesSynchronously()
    val offscreen = target as OffscreenRenderTarget
    return readImageBytes(
        offscreen.colorImage,
        offscreen.width,
        offscreen.height,
        from = VkImageLayout2.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
    )
}

internal suspend fun Renderer.performReadFramebufferAttachment(
    target: RenderTarget,
    attachment: FramebufferAttachment,
): FramebufferAttachmentData = when (attachment) {
    FramebufferAttachment.Color0 -> FramebufferAttachmentData.fromRgba8(performReadPixels(target))
    FramebufferAttachment.Depth -> FramebufferAttachmentData.unavailable(
        attachment,
        "Vulkan offscreen depth is attached for testing but is not yet retained for CPU readback.",
    )

    FramebufferAttachment.Stencil,
    FramebufferAttachment.Normal,
    -> FramebufferAttachmentData.unavailable(
        attachment,
        "The current Vulkan scene framebuffer does not allocate a ${attachment.name.lowercase()} attachment.",
    )
}

/**
 * Copies one image into host memory, transitioning it there and back.
 *
 * [from] is the layout the image is already in and returns to: an offscreen target's colour
 * attachment is left readable by a shader, while a headless stand-in for a presented image is
 * left where the frame loop put it.
 */
internal suspend fun Renderer.readImageBytes(
    image: Long,
    width: Int,
    height: Int,
    from: Int = VkImageLayout.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR.value,
): TextureAsset {
    val byteSize = (width * height * 4).toLong()
    val stagingBuffer = VulkanBuffers.vkCreateBuffer(
        device,
        VkBufferCreateInfo(
            size = byteSize,
            usage = VkBufferUsageFlagBits.VK_BUFFER_USAGE_TRANSFER_DST_BIT,
        ),
    )
    val stagingRequirements = VulkanBuffers.vkGetBufferMemoryRequirements(device, stagingBuffer)
    val stagingMemory = graphicsDevice.allocateReadbackStagingMemory(stagingRequirements)
    VulkanBuffers.vkBindBufferMemory(device, stagingBuffer, stagingMemory, 0)

    val pixels: ByteArray
    try {
        runOffscreenCommands(measureGpuTime = false) { commandBuffer ->
            VulkanImages.vkTransitionImageLayout(
                commandBuffer,
                image,
                from,
                VkImageLayout2.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
            )
            VulkanImages.vkCmdCopyImageToBuffer(
                commandBuffer,
                image,
                stagingBuffer,
                VkBufferImageCopy(imageWidth = width, imageHeight = height),
            )
            VulkanImages.vkTransitionImageLayout(
                commandBuffer,
                image,
                VkImageLayout2.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                from,
            )
        }
        pixels = VulkanBuffers.readBufferMemoryBytes(device, stagingMemory, 0, byteSize.toInt())
    } finally {
        VulkanBuffers.vkDestroyBuffer(device, stagingBuffer)
        VulkanBuffers.vkFreeMemory(device, stagingMemory)
    }
    return TextureAsset(pixels, width, height)
}
