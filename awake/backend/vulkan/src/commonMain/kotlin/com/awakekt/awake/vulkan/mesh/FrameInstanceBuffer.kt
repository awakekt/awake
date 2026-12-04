/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.mesh

import com.awakekt.awake.core.geometry.GpuDataShape
import com.awakekt.awake.render.passes.InstancePacker
import com.awakekt.awake.render.passes.InstanceWriter
import com.awakekt.awake.vulkan.device.DEFAULT_REBAR_MIN_HEAP_BYTES
import com.awakekt.awake.vulkan.device.GraphicsDevice
import com.awakekt.awake.vulkan.device.HostUniformAllocation
import com.awakekt.awake.vulkan.device.destroyOrRetire
import com.awakekt.awake.vulkan.gen.VulkanBuffers
import com.awakekt.awake.vulkan.handles.BufferHandle
import com.awakekt.awake.vulkan.models.info.VkBufferCreateInfo
import com.awakekt.awake.vulkan.models.info.VkBufferUsageFlagBits
import com.awakekt.awake.vulkan.pipeline.VulkanBufferBinding

/**
 * The per-instance sprite-strip frame index behind one particle-instanced draw call -- an
 * instance-rate vertex buffer bound at binding 3, alongside the mesh's own per-vertex buffer at
 * binding 0, [InstanceBuffer]'s model matrices at binding 1, and [AlphaInstanceBuffer]'s
 * color+alpha at binding 2 (see `RenderPipeline`'s `instanceFrame` parameter, which declares the
 * matching vertex input state).
 *
 * Same HOST_VISIBLE|HOST_COHERENT, grow-on-demand lifecycle as [InstanceBuffer] and
 * [AlphaInstanceBuffer], with `FLOATS_PER_INSTANCE = 1` (a lone `f32`). Each frame slot starts
 * unallocated and grows in powers of two from [MIN_CAPACITY] up to [maxInstances], retiring
 * outgrown buffers through the device reaper once frames in flight complete.
 */
class FrameInstanceBuffer(
    private val graphicsDevice: GraphicsDevice,
    private val maxInstances: Int = InstanceBuffer.DEFAULT_MAX_INSTANCES,
    framesInFlight: Int = 1,
) {
    private val device get() = graphicsDevice.device

    private data class FrameResources(
        val buffer: BufferHandle,
        val allocation: HostUniformAllocation,
        val capacity: Int,
        val byteSize: Long,
    ) {
        val mappedPtr: Long get() = allocation.mappedPtr

        /** This slot's buffer as the port's opaque handle -- built once, not per draw. */
        val binding = VulkanBufferBinding(buffer.handle)
        var holdsZero: Boolean = false
    }

    private val frameResources = arrayOfNulls<FrameResources>(framesInFlight)

    /** Outgrown slot buffers handed to the deferred reaper so far, for tests. */
    internal var retiredCount = 0L
        private set

    /** Current allocated instance capacity for [frameIndex], or 0 before first use. */
    internal fun capacityFor(frameIndex: Int): Int = frameResources.getOrNull(frameIndex)?.capacity ?: 0

    /** Total requested GPU buffer bytes currently held across live frame slots, for tests. */
    internal val allocatedBytes: Long
        get() {
            var total = 0L
            for (i in frameResources.indices) {
                total += frameResources[i]?.byteSize ?: 0L
            }
            return total
        }

    private val packer = InstancePacker<Float>(
        GpuDataShape.Float,
        "FrameInstanceBuffer",
        write = InstanceWriter { out, offset, frame ->
            out[offset] = frame
        },
    )

    /**
     * Writes one sprite-strip frame index per instance into [frameIndex]'s buffer, in the same
     * order as the instance matrices, growing that slot's buffer on demand. An empty list writes
     * nothing and leaves the previous contents in place.
     *
     * @param frameIndex The frame slot to write.
     * @param frames Per-instance frame indices into the sprite strip, one entry per drawn instance.
     * @throws IllegalArgumentException If [frames] holds more entries than the instance ceiling, or
     * [frameIndex] is not a valid slot.
     */
    fun update(frameIndex: Int, frames: List<Float>) {
        val count = packer.packSlice(frames, maxInstances)
        if (count == 0) return
        val resources = resourcesFor(frameIndex, frames.size)
        VulkanBuffers.writeMappedMemoryFloats(resources.mappedPtr, 0L, packer.buffer, 0, count)
        resources.holdsZero = false
    }

    internal fun fillZero(frameIndex: Int, instanceCount: Int = maxInstances) {
        require(instanceCount in 1..maxInstances) {
            "FrameInstanceBuffer fillZero count $instanceCount is outside 1..$maxInstances."
        }
        val resources = resourcesFor(frameIndex, instanceCount)
        if (resources.holdsZero) return
        val zeros = FloatArray(resources.capacity * FLOATS_PER_INSTANCE)
        VulkanBuffers.writeMappedMemoryFloats(resources.mappedPtr, 0L, zeros)
        resources.holdsZero = true
    }

    /** This frame slot's buffer, for the shared opaque feature to bind at binding 3. */
    fun binding(frameIndex: Int): VulkanBufferBinding = resourcesFor(frameIndex).binding

    /**
     * Binds [frameIndex]'s buffer as the instance-rate vertex buffer at binding 3.
     *
     * @param frameIndex The frame slot whose buffer to bind.
     * @param commandBuffer The command buffer being recorded.
     * @throws IllegalArgumentException If [frameIndex] is not a valid slot.
     */
    fun bind(frameIndex: Int, commandBuffer: Long) {
        VulkanBuffers.vkCmdBindVertexBuffer(
            commandBuffer,
            INSTANCE_FRAME_BINDING,
            resourcesFor(frameIndex).buffer.handle,
            0L,
        )
    }

    /**
     * Destroys and frees every live frame slot's buffer and memory. Call once, after the GPU has
     * finished with them.
     */
    fun destroy() {
        val vkDevice = device
        for (i in frameResources.indices) {
            val frame = frameResources[i] ?: continue
            frameResources[i] = null
            freeFrameResources(vkDevice, frame)
        }
    }

    private fun resourcesFor(frameIndex: Int, instances: Int = 1): FrameResources {
        require(frameIndex in frameResources.indices) {
            "FrameInstanceBuffer frame index $frameIndex is outside 0..${frameResources.lastIndex}."
        }
        val current = frameResources[frameIndex]
        if (current != null && current.capacity >= instances) return current
        current?.let(::retireFrameResources)
        var capacity = MIN_CAPACITY.coerceAtMost(maxInstances)
        while (capacity < instances) capacity *= 2
        capacity = capacity.coerceAtMost(maxInstances)
        val byteSize = (capacity * FLOATS_PER_INSTANCE * Float.SIZE_BYTES).toLong()
        val (buffer, allocation) = allocateHostVisibleBuffer(byteSize)
        return FrameResources(
            BufferHandle(buffer),
            allocation,
            capacity,
            byteSize,
        ).also { frameResources[frameIndex] = it }
    }

    private fun retireFrameResources(old: FrameResources) {
        val vkDevice = device
        retiredCount += 1L
        graphicsDevice.destroyOrRetire {
            freeFrameResources(vkDevice, old)
        }
    }

    private fun freeFrameResources(vkDevice: Long, frame: FrameResources) {
        if (vkDevice == 0L) return
        VulkanBuffers.vkDestroyBuffer(vkDevice, frame.buffer.handle)
        graphicsDevice.uniformMemoryPool.free(frame.allocation)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun allocateHostVisibleBuffer(byteSize: Long): Pair<Long, HostUniformAllocation> {
        val buffer = VulkanBuffers.vkCreateBuffer(
            device,
            VkBufferCreateInfo(
                size = byteSize,
                usage = VkBufferUsageFlagBits.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT,
            ),
        )
        var allocation: HostUniformAllocation? = null
        try {
            val requirements = VulkanBuffers.vkGetBufferMemoryRequirements(device, buffer)
            val allocated = graphicsDevice.uniformMemoryPool.allocate(
                requirements,
                minRebarHeapBytes = DEFAULT_REBAR_MIN_HEAP_BYTES,
            )
            allocation = allocated
            VulkanBuffers.vkBindBufferMemory(device, buffer, allocated.memory, allocated.offset)
            return buffer to allocated
        } catch (failure: Throwable) {
            VulkanBuffers.vkDestroyBuffer(device, buffer)
            allocation?.let(graphicsDevice.uniformMemoryPool::free)
            throw failure
        }
    }

    /** Binding index and stride constants for the per-instance frame-index stream. */
    companion object {
        /**
         * Vertex-buffer binding index of the per-instance frame stream: 3, after the mesh at 0, the
         * model matrices at 1 and the colours at 2.
         */
        const val INSTANCE_FRAME_BINDING = 3

        /** Floats per instance: 1, a lone `f32` frame index. */
        val FLOATS_PER_INSTANCE = GpuDataShape.Float.componentCount

        internal const val MIN_CAPACITY = 16
    }
}
