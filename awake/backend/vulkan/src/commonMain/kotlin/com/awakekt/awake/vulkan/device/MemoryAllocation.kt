/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.device

import com.awakekt.awake.vulkan.Version.Companion.vkVersion
import com.awakekt.awake.vulkan.enums.VkResult
import com.awakekt.awake.vulkan.enums.flags.VkMemoryPropertyFlagBits
import com.awakekt.awake.vulkan.gen.VulkanBuffers
import com.awakekt.awake.vulkan.models.VkMemoryRequirements
import com.awakekt.awake.vulkan.models.info.VkMemoryAllocateInfo
import com.awakekt.awake.vulkan.utils.VkResultException

/**
 * Shared Vulkan memory-placement helpers:
 * - Mobile TBDR transient attachments prefer `DEVICE_LOCAL | LAZILY_ALLOCATED` (zero physical DRAM
 *   allocation / zero tile writeback on Adreno & Mali), falling back to dedicated `DEVICE_LOCAL`.
 * - Sampled render targets and depth arrays use Vulkan 1.1 dedicated allocation when the driver
 *   reports `prefersDedicatedAllocation || requiresDedicatedAllocation` (enabling UBWC/AFBC/DCC).
 * - Hot CPU-written / GPU-read uniform & dynamic buffers prefer `DEVICE_LOCAL | HOST_VISIBLE |
 *   HOST_COHERENT` on ReBAR/SAM and mobile UMA heaps, falling back cleanly on legacy 256 MB BAR
 *   exhaustion or absent ReBAR.
 * - CPU pixel readback buffers prefer `HOST_VISIBLE | HOST_COHERENT | HOST_CACHED`.
 */
internal const val DEFAULT_REBAR_MIN_HEAP_BYTES: Long = 512L * 1024L * 1024L
internal const val SMALL_UBO_REBAR_MIN_HEAP_BYTES: Long = 0L

private const val DEVICE_LOCAL =
    VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT

private const val HOST_VISIBLE_COHERENT =
    VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT or
        VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT

private const val HOST_VISIBLE_COHERENT_CACHED =
    HOST_VISIBLE_COHERENT or VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_HOST_CACHED_BIT

private const val DEVICE_LOCAL_LAZY =
    DEVICE_LOCAL or VkMemoryPropertyFlagBits.VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT

private const val MAX_MEMORY_TYPE_INDEX = 31

/** Result of [allocateMemoryWithFallback]: the native `VkDeviceMemory` handle and chosen type index. */
internal data class AllocatedMemory(
    val memory: Long,
    val memoryTypeIndex: Int,
)

/** Parameters describing one Vulkan memory allocation attempt with ordered property fallback. */
internal data class MemoryAllocationRequest(
    val size: Long,
    val typeFilter: Int,
    val preferredProperties: Int,
    val requiredProperties: Int,
    val preferredFirstType: Int = -1,
)

/**
 * Allocates memory for a `VK_IMAGE_USAGE_TRANSIENT_ATTACHMENT_BIT` image (MSAA colour or scene
 * depth with `storeOp = DONT_CARE`). Prefers `DEVICE_LOCAL | LAZILY_ALLOCATED` on TBDR mobile GPUs
 * and falls back to driver-optimal `DEVICE_LOCAL` (and shared memory on small-VRAM OOM).
 */
internal fun GraphicsDevice.allocateTransientAttachmentMemory(
    image: Long,
    requirements: VkMemoryRequirements,
): Long {
    val lazyType = VulkanBuffers.findPreferredMemoryType(
        physicalDevice,
        requirements.memoryTypeBits,
        DEVICE_LOCAL_LAZY,
        DEVICE_LOCAL_LAZY,
    )
    if (lazyType >= 0) {
        try {
            return VulkanBuffers.vkAllocateMemory(
                device,
                VkMemoryAllocateInfo(requirements.size, lazyType),
            )
        } catch (error: VkResultException) {
            if (!isMemoryExhausted(error.result)) {
                throw enrichAllocationError(error, requirements.size, requirements.memoryTypeBits, DEVICE_LOCAL_LAZY, 0, 1 shl lazyType)
            }
        }
    }
    return allocateDeviceImageMemory(image, requirements)
}

/**
 * Allocates `DEVICE_LOCAL` memory for a render target or depth image, using Vulkan 1.1
 * `VkMemoryDedicatedAllocateInfo` when the driver prefers or requires a dedicated allocation, and
 * falling back to any allowed memory type in [requirements] if a small dedicated VRAM heap runs
 * out of space (e.g., integrated GPUs with a 256-512 MB UMA carve-out).
 */
internal fun GraphicsDevice.allocateDeviceImageMemory(
    image: Long,
    requirements: VkMemoryRequirements,
): Long = allocateMemoryWithFallback(
    request = MemoryAllocationRequest(
        size = requirements.size,
        typeFilter = requirements.memoryTypeBits,
        preferredProperties = DEVICE_LOCAL,
        requiredProperties = 0,
    ),
    findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
    onExhausted = ::reclaimEmptyMemorySlabs,
    allocate = { size, typeIndex ->
        VulkanBuffers.vkAllocateDedicatedImageMemory(
            device = device,
            allocationSize = size,
            memoryTypeIndex = typeIndex,
            image = image,
            deviceApiVersion = effectiveApiVersion.vkVersion,
        )
    },
).memory

/**
 * Allocates `DEVICE_LOCAL` memory for a buffer, falling back to any allowed memory type in
 * [requirements] if the dedicated VRAM heap is exhausted.
 */
internal fun GraphicsDevice.allocateDeviceBufferMemory(
    requirements: VkMemoryRequirements,
): Long = allocateMemoryWithFallback(
    request = MemoryAllocationRequest(
        size = requirements.size,
        typeFilter = requirements.memoryTypeBits,
        preferredProperties = DEVICE_LOCAL,
        requiredProperties = 0,
    ),
    findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
    onExhausted = ::reclaimEmptyMemorySlabs,
    allocate = { size, typeIndex ->
        VulkanBuffers.vkAllocateMemory(device, VkMemoryAllocateInfo(size, typeIndex))
    },
).memory

/**
 * Allocates `HOST_VISIBLE | HOST_COHERENT` memory for GPU-read buffers (UBOs, instance buffers,
 * dynamic vertex/index buffers). Prefers `DEVICE_LOCAL | HOST_VISIBLE | HOST_COHERENT` on ReBAR/UMA
 * heaps of at least [minRebarHeapBytes] bytes, transparently falling back to remaining host-visible
 * memory types without retrying an exhausted BAR heap.
 */
internal fun GraphicsDevice.allocateHostVisibleBufferMemory(
    requirements: VkMemoryRequirements,
    minRebarHeapBytes: Long = DEFAULT_REBAR_MIN_HEAP_BYTES,
): Long {
    val fastType = VulkanBuffers.findDeviceLocalHostVisibleMemoryType(
        physicalDevice,
        requirements.memoryTypeBits,
        minRebarHeapBytes,
    )
    return allocateMemoryWithFallback(
        request = MemoryAllocationRequest(
            size = requirements.size,
            typeFilter = requirements.memoryTypeBits,
            preferredProperties = HOST_VISIBLE_COHERENT,
            requiredProperties = HOST_VISIBLE_COHERENT,
            preferredFirstType = fastType,
        ),
        findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
        onExhausted = ::reclaimEmptyMemorySlabs,
        allocate = { size, typeIndex ->
            VulkanBuffers.vkAllocateMemory(device, VkMemoryAllocateInfo(size, typeIndex))
        },
    ).memory
}

/**
 * Allocates `HOST_VISIBLE | HOST_COHERENT` memory for CPU-to-GPU staging buffers. Prefers a
 * non-`DEVICE_LOCAL` system-RAM heap when available so multi-megabyte staging allocations do not
 * consume small BAR or UMA VRAM carve-outs, falling back cleanly to any `HOST_VISIBLE | HOST_COHERENT`
 * type on unified-memory GPUs or if the preferred heap is exhausted.
 */
internal fun GraphicsDevice.allocateStagingBufferMemory(
    requirements: VkMemoryRequirements,
): Long {
    val systemRamType = findNonDeviceLocalMemoryType(
        typeFilter = requirements.memoryTypeBits,
        requiredProperties = HOST_VISIBLE_COHERENT,
        findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
    )
    return allocateMemoryWithFallback(
        request = MemoryAllocationRequest(
            size = requirements.size,
            typeFilter = requirements.memoryTypeBits,
            preferredProperties = HOST_VISIBLE_COHERENT,
            requiredProperties = HOST_VISIBLE_COHERENT,
            preferredFirstType = systemRamType,
        ),
        findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
        onExhausted = ::reclaimEmptyMemorySlabs,
        allocate = { size, typeIndex ->
            VulkanBuffers.vkAllocateMemory(device, VkMemoryAllocateInfo(size, typeIndex))
        },
    ).memory
}

/**
 * Allocates `HOST_VISIBLE | HOST_COHERENT` staging memory for CPU readback (such as `readPixels`),
 * preferring `HOST_CACHED` when available so CPU reads avoid uncached write-combined stalls.
 */
internal fun GraphicsDevice.allocateReadbackStagingMemory(requirements: VkMemoryRequirements): Long =
    allocateMemoryWithFallback(
        request = MemoryAllocationRequest(
            size = requirements.size,
            typeFilter = requirements.memoryTypeBits,
            preferredProperties = HOST_VISIBLE_COHERENT_CACHED,
            requiredProperties = HOST_VISIBLE_COHERENT,
        ),
        findType = { mask, props -> VulkanBuffers.findPreferredMemoryType(physicalDevice, mask, props, props) },
        onExhausted = ::reclaimEmptyMemorySlabs,
        allocate = { size, typeIndex ->
            VulkanBuffers.vkAllocateMemory(device, VkMemoryAllocateInfo(size, typeIndex))
        },
    ).memory

private fun GraphicsDevice.reclaimEmptyMemorySlabs() {
    deviceMemoryAllocator.trimEmptySlabs()
    uniformMemoryPool.trimEmptySlabs()
}

/**
 * Finds the first memory type allowed by [typeFilter] that satisfies [requiredProperties] without
 * carrying `VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT`, or `-1` on unified-memory GPUs where every
 * matching type is device-local.
 */
internal fun findNonDeviceLocalMemoryType(
    typeFilter: Int,
    requiredProperties: Int,
    findType: (mask: Int, properties: Int) -> Int,
): Int {
    var remaining = typeFilter
    var result = -1
    while (remaining != 0 && result < 0) {
        val candidate = findType(remaining, requiredProperties)
        val bit = if (candidate in 0..MAX_MEMORY_TYPE_INDEX) 1 shl candidate else 0
        if (bit == 0 || (remaining and bit) == 0) {
            remaining = 0
        } else {
            remaining = remaining and bit.inv()
            if (findType(bit, DEVICE_LOCAL) != candidate) {
                result = candidate
            }
        }
    }
    return result
}

/**
 * Attempts Vulkan memory allocation across ordered memory-type candidates allowed by
 * [MemoryAllocationRequest.typeFilter], never retrying a previously exhausted memory type:
 * 1. [MemoryAllocationRequest.preferredFirstType], if valid and allowed.
 * 2. Every remaining type matching [MemoryAllocationRequest.preferredProperties].
 * 3. Every remaining type matching [MemoryAllocationRequest.requiredProperties].
 *
 * Out-of-memory and allocation-object limit results (`VK_ERROR_OUT_OF_DEVICE_MEMORY`,
 * `VK_ERROR_OUT_OF_HOST_MEMORY`, `VK_ERROR_TOO_MANY_OBJECTS`) optionally invoke [onExhausted] once
 * (e.g. to release empty pooled slabs) and retry the candidate before falling back to remaining
 * allowed memory types; other driver errors propagate immediately with full allocation context
 * (`result`, `size`, masks) attached to [VkResultException.message].
 */
internal fun allocateMemoryWithFallback(
    request: MemoryAllocationRequest,
    findType: (mask: Int, properties: Int) -> Int,
    onExhausted: (() -> Unit)? = null,
    allocate: (size: Long, memoryTypeIndex: Int) -> Long,
): AllocatedMemory = FallbackAllocator(request, findType, onExhausted, allocate).allocate()

private class FallbackAllocator(
    private val request: MemoryAllocationRequest,
    private val findType: (mask: Int, properties: Int) -> Int,
    private val onExhausted: (() -> Unit)?,
    private val allocateFn: (size: Long, memoryTypeIndex: Int) -> Long,
) {
    private var triedMask = 0
    private var reclaimed = false
    private var lastError: VkResultException? = null

    fun allocate(): AllocatedMemory {
        val result = tryPreferredFirst()
            ?: tryPreferredProperties()
            ?: tryMatchingProperties(request.requiredProperties)
        if (result != null) return result
        val failure = lastError
        if (failure != null) {
            throw enrichAllocationError(
                error = failure,
                size = request.size,
                typeFilter = request.typeFilter,
                preferredProperties = request.preferredProperties,
                requiredProperties = request.requiredProperties,
                triedMask = triedMask,
            )
        }
        error(
            "No suitable Vulkan memory type (size=${request.size}, " +
                "typeFilter=0x${request.typeFilter.toUInt().toString(16)}, " +
                "preferred=0x${request.preferredProperties.toUInt().toString(16)}, " +
                "required=0x${request.requiredProperties.toUInt().toString(16)})",
        )
    }

    private fun tryPreferredFirst(): AllocatedMemory? {
        val first = request.preferredFirstType
        val allowed = first in 0..MAX_MEMORY_TYPE_INDEX && (request.typeFilter and (1 shl first)) != 0
        return if (allowed) tryCandidate(first) else null
    }

    private fun tryPreferredProperties(): AllocatedMemory? =
        if (request.preferredProperties != request.requiredProperties) {
            tryMatchingProperties(request.preferredProperties)
        } else {
            null
        }

    private fun tryMatchingProperties(properties: Int): AllocatedMemory? {
        var found: AllocatedMemory? = null
        var candidate = nextCandidate(properties)
        while (found == null && candidate >= 0) {
            found = tryCandidate(candidate)
            if (found == null) {
                candidate = nextCandidate(properties)
            }
        }
        return found
    }

    private fun nextCandidate(properties: Int): Int {
        val remaining = request.typeFilter and triedMask.inv()
        val candidate = if (remaining != 0) findType(remaining, properties) else -1
        val valid = candidate in 0..MAX_MEMORY_TYPE_INDEX && (remaining and (1 shl candidate)) != 0
        return if (valid) candidate else -1
    }

    private fun tryCandidate(candidate: Int): AllocatedMemory? {
        triedMask = triedMask or (1 shl candidate)
        return try {
            AllocatedMemory(allocateFn(request.size, candidate), candidate)
        } catch (error: VkResultException) {
            if (!isMemoryExhausted(error.result)) throw enrichError(error)
            if (!reclaimed && onExhausted != null) {
                retryAfterReclaim(candidate)
            } else {
                lastError = error
                null
            }
        }
    }

    private fun retryAfterReclaim(candidate: Int): AllocatedMemory? {
        reclaimed = true
        onExhausted?.invoke()
        return try {
            AllocatedMemory(allocateFn(request.size, candidate), candidate)
        } catch (retryError: VkResultException) {
            if (!isMemoryExhausted(retryError.result)) throw enrichError(retryError)
            lastError = retryError
            null
        }
    }

    private fun enrichError(error: VkResultException): VkResultException = enrichAllocationError(
        error = error,
        size = request.size,
        typeFilter = request.typeFilter,
        preferredProperties = request.preferredProperties,
        requiredProperties = request.requiredProperties,
        triedMask = triedMask,
    )
}

internal fun isMemoryExhausted(result: VkResult): Boolean =
    result == VkResult.VK_ERROR_OUT_OF_DEVICE_MEMORY ||
        result == VkResult.VK_ERROR_OUT_OF_HOST_MEMORY ||
        result == VkResult.VK_ERROR_TOO_MANY_OBJECTS

@Suppress("LongParameterList")
private fun enrichAllocationError(
    error: VkResultException,
    size: Long,
    typeFilter: Int,
    preferredProperties: Int,
    requiredProperties: Int,
    triedMask: Int,
): VkResultException {
    val detail = "${error.message} (result=${error.result}, size=$size, " +
        "typeFilter=0x${typeFilter.toUInt().toString(16)}, " +
        "preferred=0x${preferredProperties.toUInt().toString(16)}, " +
        "required=0x${requiredProperties.toUInt().toString(16)}, " +
        "triedMask=0x${triedMask.toUInt().toString(16)})"
    return VkResultException(detail, error.result)
}
