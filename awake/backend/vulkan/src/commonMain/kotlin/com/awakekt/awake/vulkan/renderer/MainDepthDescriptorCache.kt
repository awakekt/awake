/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.device.destroyOrRetire
import com.awakekt.awake.vulkan.enums.VkImageLayout
import com.awakekt.awake.vulkan.gen.VulkanDescriptors
import com.awakekt.awake.vulkan.models.info.VkDescriptorImageInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorPoolCreateInfo
import com.awakekt.awake.vulkan.models.info.VkDescriptorPoolSize
import com.awakekt.awake.vulkan.models.info.VkDescriptorType

/**
 * Caches one `SceneDepth` descriptor set (and its 1-set pool) per main-pass depth image view so
 * post-opaque features can sample the main pass's read-only depth attachment directly without a
 * duplicate camera-space depth pre-pass.
 *
 * Entries are retired through [GraphicsDevice.destroyOrRetire] whenever swapchain depth views or
 * offscreen targets are released, and synchronously destroyed on [Renderer.destroy].
 */
internal class MainDepthDescriptorCache(
    private val graphicsDevice: GraphicsDevice,
    private val descriptorSetLayout: Long,
    private val sampler: Long,
) {
    private data class Entry(val pool: Long, val set: Long)

    private val entries = HashMap<Long, Entry>()

    /** Returns the cached `SceneDepth` descriptor set sampling [depthImageView] in `DEPTH_STENCIL_READ_ONLY_OPTIMAL`. */
    fun descriptorSetFor(depthImageView: Long): Long {
        require(depthImageView != 0L) { "Main-pass depth image view must be non-zero to sample SceneDepth." }
        entries[depthImageView]?.let { return it.set }
        val device = graphicsDevice.device
        val pool = VulkanDescriptors.vkCreateDescriptorPool(
            device,
            VkDescriptorPoolCreateInfo(
                maxSets = 1,
                pPoolSizes = arrayOf(
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, descriptorCount = 1),
                    VkDescriptorPoolSize(type = VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER, descriptorCount = 1),
                ),
            ),
        )
        val set = VulkanDescriptors.vkAllocateDescriptorSet(device, pool, descriptorSetLayout)
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            0,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,
            VkDescriptorImageInfo(
                sampler = 0L,
                imageView = depthImageView,
                imageLayout = VkImageLayout.VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL.value,
            ),
        )
        VulkanDescriptors.vkUpdateDescriptorSetImage(
            device,
            set,
            1,
            VkDescriptorType.VK_DESCRIPTOR_TYPE_SAMPLER,
            VkDescriptorImageInfo(sampler = sampler, imageView = 0L),
        )
        entries[depthImageView] = Entry(pool, set)
        return set
    }

    /** Retires the descriptor pool referencing [depthImageView], safe when frames in flight may still read it. */
    fun retire(depthImageView: Long) {
        if (depthImageView == 0L) return
        val removed = entries.remove(depthImageView) ?: return
        val vkDevice = graphicsDevice.device
        graphicsDevice.destroyOrRetire {
            if (vkDevice != 0L) VulkanDescriptors.vkDestroyDescriptorPool(vkDevice, removed.pool)
        }
    }

    /** Destroys every cached descriptor pool synchronously after the device is idle. */
    fun destroy() {
        val vkDevice = graphicsDevice.device
        if (vkDevice != 0L) {
            entries.values.forEach { VulkanDescriptors.vkDestroyDescriptorPool(vkDevice, it.pool) }
        }
        entries.clear()
    }
}
