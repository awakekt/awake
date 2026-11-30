/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.device

import com.awakekt.awake.vulkan.enums.VkResult
import com.awakekt.awake.vulkan.utils.VkResultException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DebugMessengerSetupTest {

    @Test
    fun returnsHandleWhenDebugMessengerCreationSucceeds() {
        val warnings = mutableListOf<String>()
        val handle = createOptionalDebugMessenger(onUnavailable = warnings::add) { 42L }
        assertEquals(42L, handle)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun fallsBackToZeroWhenLoaderOmitsDebugUtilsEntrypoint() {
        val warnings = mutableListOf<String>()
        val handle = createOptionalDebugMessenger(onUnavailable = warnings::add) {
            throw VkResultException("vkCreateDebugUtilsMessengerEXT needs an instance with VK_EXT_debug_utils", VkResult.VK_ERROR_EXTENSION_NOT_PRESENT)
        }
        assertEquals(0L, handle)
        assertEquals(1, warnings.size)
        assertTrue("vkCreateDebugUtilsMessengerEXT is unavailable" in warnings.single())
    }

    @Test
    fun rethrowsOtherVulkanErrors() {
        val err = assertFailsWith<VkResultException> {
            createOptionalDebugMessenger {
                throw VkResultException("oom", VkResult.VK_ERROR_OUT_OF_HOST_MEMORY)
            }
        }
        assertEquals(VkResult.VK_ERROR_OUT_OF_HOST_MEMORY, err.result)
    }
}
