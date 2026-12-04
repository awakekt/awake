/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.device

import com.awakekt.awake.vulkan.enums.VkResult
import com.awakekt.awake.vulkan.enums.flags.VkMemoryPropertyFlagBits
import com.awakekt.awake.vulkan.utils.VkResultException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemoryAllocationFallbackTest {

    private companion object {
        const val DEVICE_LOCAL = VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT
        const val HOST_VISIBLE = VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
        const val HOST_COHERENT = VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT
        const val HOST_CACHED = VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_CACHED_BIT
        const val HOST_VISIBLE_COHERENT = HOST_VISIBLE or HOST_COHERENT
    }

    private fun finderFor(memoryTypes: IntArray): (Int, Int) -> Int = { mask, props ->
        memoryTypes.indices.firstOrNull { index ->
            (mask and (1 shl index)) != 0 && (memoryTypes[index] and props) == props
        } ?: -1
    }

    @Test
    fun deviceLocalFallsBackToSharedSystemRamWhenSmallVramHeapIsExhausted() {
        // Integrated GPU layout: type 0 = small DEVICE_LOCAL carve-out, type 1 = shared HOST_VISIBLE RAM,
        // type 2 = 256 MB DEVICE_LOCAL | HOST_VISIBLE BAR.
        val types = intArrayOf(
            DEVICE_LOCAL,
            HOST_VISIBLE_COHERENT,
            DEVICE_LOCAL or HOST_VISIBLE_COHERENT,
        )
        val attempts = mutableListOf<Int>()
        val allocated = allocateMemoryWithFallback(
            request = MemoryAllocationRequest(
                size = 8L * 1024L * 1024L,
                typeFilter = 0b111,
                preferredProperties = DEVICE_LOCAL,
                requiredProperties = 0,
            ),
            findType = finderFor(types),
            allocate = { _, typeIndex ->
                attempts += typeIndex
                if ((types[typeIndex] and DEVICE_LOCAL) != 0) {
                    throw VkResultException("vkAllocateMemory failed", VkResult.VK_ERROR_OUT_OF_DEVICE_MEMORY)
                }
                0xCAFE_0000L + typeIndex
            },
        )
        assertEquals(listOf(0, 2, 1), attempts, "Exhausted DEVICE_LOCAL types must fall back to shared system RAM")
        assertEquals(1, allocated.memoryTypeIndex)
        assertEquals(0xCAFE_0001L, allocated.memory)
    }

    @Test
    fun hostVisibleFallbackNeverRetriesExhaustedBarTypeEvenWhenItIsFirstMatchingBit() {
        // Driver exposes DEVICE_LOCAL | HOST_VISIBLE BAR at index 0 before plain HOST_VISIBLE RAM at index 1.
        val types = intArrayOf(
            DEVICE_LOCAL or HOST_VISIBLE_COHERENT,
            HOST_VISIBLE_COHERENT,
            HOST_VISIBLE_COHERENT or HOST_CACHED,
        )
        val attempts = mutableListOf<Int>()
        val allocated = allocateMemoryWithFallback(
            request = MemoryAllocationRequest(
                size = 1L * 1024L * 1024L,
                typeFilter = 0b111,
                preferredProperties = HOST_VISIBLE_COHERENT,
                requiredProperties = HOST_VISIBLE_COHERENT,
                preferredFirstType = 0,
            ),
            findType = finderFor(types),
            allocate = { _, typeIndex ->
                attempts += typeIndex
                if (typeIndex == 0) {
                    throw VkResultException("BAR full", VkResult.VK_ERROR_OUT_OF_DEVICE_MEMORY)
                }
                0xBEEF_0000L + typeIndex
            },
        )
        assertEquals(listOf(0, 1), attempts, "Fallback must exclude already-exhausted preferredFirstType")
        assertEquals(1, allocated.memoryTypeIndex)
    }

    @Test
    fun findNonDeviceLocalMemoryTypeSkipsBarHeapAndHandlesUnifiedMemory() {
        val apuTypes = intArrayOf(
            DEVICE_LOCAL,
            DEVICE_LOCAL or HOST_VISIBLE_COHERENT,
            HOST_VISIBLE_COHERENT,
        )
        assertEquals(
            2,
            findNonDeviceLocalMemoryType(0b111, HOST_VISIBLE_COHERENT, finderFor(apuTypes)),
            "Staging should select non-DEVICE_LOCAL host-visible RAM over a BAR heap",
        )

        val unifiedTypes = intArrayOf(
            DEVICE_LOCAL,
            DEVICE_LOCAL or HOST_VISIBLE_COHERENT,
        )
        assertEquals(
            -1,
            findNonDeviceLocalMemoryType(0b11, HOST_VISIBLE_COHERENT, finderFor(unifiedTypes)),
            "Unified-memory GPUs have no non-DEVICE_LOCAL type and return -1 cleanly",
        )
    }

    @Test
    fun nonOomDriverErrorPropagatesImmediatelyWithDiagnosticContext() {
        val types = intArrayOf(DEVICE_LOCAL, HOST_VISIBLE_COHERENT)
        val attempts = mutableListOf<Int>()
        val failure = assertFailsWith<VkResultException> {
            allocateMemoryWithFallback(
                request = MemoryAllocationRequest(
                    size = 4096L,
                    typeFilter = 0b11,
                    preferredProperties = DEVICE_LOCAL,
                    requiredProperties = 0,
                ),
                findType = finderFor(types),
                allocate = { _, typeIndex ->
                    attempts += typeIndex
                    throw VkResultException("There was a problem executing vkAllocateMemory", VkResult.VK_ERROR_DEVICE_LOST)
                },
            )
        }
        assertEquals(listOf(0), attempts, "Non-OOM errors must not retry other memory types")
        assertEquals(VkResult.VK_ERROR_DEVICE_LOST, failure.result)
        assertTrue("result=VK_ERROR_DEVICE_LOST" in failure.message, failure.message)
        assertTrue("size=4096" in failure.message, failure.message)
        assertTrue("triedMask=0x1" in failure.message, failure.message)
    }

    @Test
    fun allHeapsExhaustedThrowsEnrichedOomException() {
        val types = intArrayOf(DEVICE_LOCAL, HOST_VISIBLE_COHERENT)
        val failure = assertFailsWith<VkResultException> {
            allocateMemoryWithFallback(
                request = MemoryAllocationRequest(
                    size = 16L * 1024L * 1024L,
                    typeFilter = 0b11,
                    preferredProperties = DEVICE_LOCAL,
                    requiredProperties = 0,
                ),
                findType = finderFor(types),
                allocate = { _, _ ->
                    throw VkResultException("There was a problem executing vkAllocateMemory", VkResult.VK_ERROR_OUT_OF_DEVICE_MEMORY)
                },
            )
        }
        assertEquals(VkResult.VK_ERROR_OUT_OF_DEVICE_MEMORY, failure.result)
        assertTrue("result=VK_ERROR_OUT_OF_DEVICE_MEMORY" in failure.message, failure.message)
        assertTrue("size=16777216" in failure.message, failure.message)
        assertTrue("triedMask=0x3" in failure.message, failure.message)
    }

    @Test
    fun tooManyObjectsTriggersReclaimRetryAndFallsBackAcrossRemainingMemoryTypes() {
        // Mirrors AMD Radeon iGPU Windows crash (size=2796228, typeFilter=0xf, preferred/required=0x6):
        // type 1 fails with VK_ERROR_TOO_MANY_OBJECTS even after reclaim, while type 2 succeeds.
        val types = intArrayOf(
            DEVICE_LOCAL,
            HOST_VISIBLE_COHERENT,
            HOST_VISIBLE_COHERENT or HOST_CACHED,
            DEVICE_LOCAL or HOST_VISIBLE_COHERENT,
        )
        val attempts = mutableListOf<Int>()
        var reclaimCalls = 0
        val allocated = allocateMemoryWithFallback(
            request = MemoryAllocationRequest(
                size = 2_796_228L,
                typeFilter = 0xf,
                preferredProperties = HOST_VISIBLE_COHERENT,
                requiredProperties = HOST_VISIBLE_COHERENT,
                preferredFirstType = 1,
            ),
            findType = finderFor(types),
            onExhausted = { reclaimCalls += 1 },
            allocate = { _, typeIndex ->
                attempts += typeIndex
                if (typeIndex == 1) {
                    throw VkResultException("vkAllocateMemory failed", VkResult.VK_ERROR_TOO_MANY_OBJECTS)
                }
                0xABCD_0000L + typeIndex
            },
        )
        assertEquals(1, reclaimCalls, "Reclaim hook must run once on first VK_ERROR_TOO_MANY_OBJECTS")
        assertEquals(listOf(1, 1, 2), attempts, "Must retry candidate once after reclaim, then fall back to type 2")
        assertEquals(2, allocated.memoryTypeIndex)
        assertEquals(0xABCD_0002L, allocated.memory)
    }

    @Test
    fun tooManyObjectsRecoversOnSameMemoryTypeWhenReclaimFreesObjects() {
        val types = intArrayOf(HOST_VISIBLE_COHERENT)
        var reclaimed = false
        val allocated = allocateMemoryWithFallback(
            request = MemoryAllocationRequest(
                size = 2_796_228L,
                typeFilter = 0b1,
                preferredProperties = HOST_VISIBLE_COHERENT,
                requiredProperties = HOST_VISIBLE_COHERENT,
            ),
            findType = finderFor(types),
            onExhausted = { reclaimed = true },
            allocate = { _, _ ->
                if (!reclaimed) {
                    throw VkResultException("vkAllocateMemory failed", VkResult.VK_ERROR_TOO_MANY_OBJECTS)
                }
                0x1234_5678L
            },
        )
        assertTrue(reclaimed)
        assertEquals(0x1234_5678L, allocated.memory)
    }
}
