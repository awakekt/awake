/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.device

import com.awakekt.awake.vulkan.enums.VkResult
import com.awakekt.awake.vulkan.utils.VkResultException

/**
 * Creates the optional `VkDebugUtilsMessengerEXT` handle. Some Android 14/15 OEM Vulkan loaders
 * advertise `VK_EXT_debug_utils` in `vkEnumerateInstanceExtensionProperties` while
 * `vkGetInstanceProcAddr(instance, "vkCreateDebugUtilsMessengerEXT")` still returns null when no
 * validation layer is loaded; continue without a debug messenger instead of aborting startup.
 */
internal fun createOptionalDebugMessenger(
    onUnavailable: (String) -> Unit = ::println,
    create: () -> Long,
): Long = try {
    create()
} catch (e: VkResultException) {
    if (e.result != VkResult.VK_ERROR_EXTENSION_NOT_PRESENT) throw e
    onUnavailable(
        "Awake/Vulkan: VK_EXT_debug_utils was listed on the instance but " +
            "vkCreateDebugUtilsMessengerEXT is unavailable; continuing without debug messenger",
    )
    0L
}
