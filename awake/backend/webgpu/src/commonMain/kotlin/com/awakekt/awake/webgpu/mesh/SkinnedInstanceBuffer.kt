/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.mesh

import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.render.command.NO_PALETTE_REVISION
import com.awakekt.awake.render.passes.InstanceTintPacker
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.renderer.SkinnedInstanceLayout
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.pipeline.WebGpuBindGroupHandle
import com.awakekt.awake.webgpu.pipeline.WebGpuPipelineHandle
import com.awakekt.awake.webgpu.pipeline.createBindGroupReleasingLayout
import com.awakekt.awake.webgpu.pipeline.hasBindingGroup
import com.awakekt.awake.webgpu.renderer.sameBitsAs
import com.awakekt.awake.webgpu.writeBufferFloats
import io.ygdrasil.webgpu.BindGroupDescriptor
import io.ygdrasil.webgpu.BindGroupEntry
import io.ygdrasil.webgpu.BufferBinding
import io.ygdrasil.webgpu.BufferDescriptor
import io.ygdrasil.webgpu.GPUBindGroup
import io.ygdrasil.webgpu.GPUBuffer
import io.ygdrasil.webgpu.GPUBufferUsage
import io.ygdrasil.webgpu.GPUQueue
import io.ygdrasil.webgpu.GPURenderPipeline

/**
 * The per-instance joint palettes and tints behind one animated instanced draw call -- [InstanceBuffer]'s
 * animated companion, mirroring Vulkan's `SkinnedInstanceBuffer` (see its doc comment for why
 * this is a storage buffer rather than a vertex attribute or a uniform array). The shader reads
 * palettes at binding 0 and RGBA tints at binding 1, both indexed by `instance_index`.
 *
 * Bound as bind group 3 (`@group(3)`), not group 0: group 0 holds the shared
 * `viewProjection` + light uniform, which every animated instanced draw call can share, while
 * this buffer is per draw call.
 */
class SkinnedInstanceBuffer(
    private val graphicsDevice: GraphicsDevice,
    /** Hard ceiling on animated instances per draw call. Each one costs [FLOATS_PER_INSTANCE]
     * palette floats plus four tint floats, approximately 16x what a static instance costs in [InstanceBuffer] -- raising this is a
     * real memory decision. [update] fails loudly naming it rather than silently truncating. */
    private val maxInstances: Int = DEFAULT_MAX_INSTANCES,
) {
    private val paletteByteSize = (maxInstances.toLong() * FLOATS_PER_INSTANCE * Float.SIZE_BYTES).toULong()
    private val tintByteSize = (maxInstances.toLong() * SkinnedInstanceLayout.TINT_FLOATS * Float.SIZE_BYTES).toULong()
    private val tintPacker = InstanceTintPacker()

    private val buffer: GPUBuffer = graphicsDevice.wgpuContext.device.createBuffer(
        BufferDescriptor(
            size = paletteByteSize + tintByteSize,
            usage = GPUBufferUsage.Storage or GPUBufferUsage.CopyDst,
        ),
    )

    private class ResidentFloatSlice {
        private var cached: FloatArray? = null
        private var count = 0

        fun uploadIfChanged(queue: GPUQueue, buffer: GPUBuffer, offset: ULong, floats: FloatArray, floatCount: Int): Boolean {
            val held = cached
            if (held != null && count == floatCount && held.sameBitsAs(floats, floatCount)) return false
            queue.writeBufferFloats(buffer, offset, floats, floatCount)
            val target = if (held != null && held.size >= floatCount) {
                held
            } else {
                FloatArray(floatCount).also { cached = it }
            }
            floats.copyInto(target, 0, 0, floatCount)
            count = floatCount
            return true
        }
    }

    private class PaletteSlotTracker(capacity: Int) {
        private val slotRevisions = LongArray(capacity) { UNWRITTEN_SLOT_REVISION }
        private val slotFloatCounts = IntArray(capacity) { -1 }
        private val slotCopies = arrayOfNulls<FloatArray>(capacity)

        fun uploadBatch(
            queue: GPUQueue,
            buffer: GPUBuffer,
            palettes: List<FloatArray>,
            paletteRevisions: LongArray?,
            revisionOffset: Int,
        ): Int {
            var written = 0
            for (slot in 0 until palettes.size) {
                val palette = palettes[slot]
                require(palette.size <= FLOATS_PER_INSTANCE) {
                    "Joint palette ${palette.size} floats exceeds MAX_JOINTS ($MAX_JOINTS) * 16."
                }
                val revIndex = revisionOffset + slot
                val rev = if (paletteRevisions != null && revIndex in paletteRevisions.indices) {
                    paletteRevisions[revIndex]
                } else {
                    NO_PALETTE_REVISION
                }
                if (uploadSlot(queue, buffer, slot, palette, rev)) {
                    written += 1
                }
            }
            return written
        }

        private fun uploadSlot(queue: GPUQueue, buffer: GPUBuffer, slot: Int, palette: FloatArray, rev: Long): Boolean =
            if (rev != NO_PALETTE_REVISION) {
                uploadTrackedSlot(queue, buffer, slot, palette, rev)
            } else {
                uploadUntrackedSlot(queue, buffer, slot, palette)
            }

        private fun uploadTrackedSlot(queue: GPUQueue, buffer: GPUBuffer, slot: Int, palette: FloatArray, rev: Long): Boolean {
            val activeFloats = palette.size
            if (slotRevisions[slot] == rev && slotFloatCounts[slot] == activeFloats) return false
            if (activeFloats > 0) {
                queue.writeBufferFloats(buffer, slot.toULong() * PALETTE_STRIDE_BYTES, palette, activeFloats)
            }
            slotRevisions[slot] = rev
            slotFloatCounts[slot] = activeFloats
            slotCopies[slot] = null
            return true
        }

        private fun uploadUntrackedSlot(queue: GPUQueue, buffer: GPUBuffer, slot: Int, palette: FloatArray): Boolean {
            val activeFloats = palette.size
            val copy = slotCopies[slot]
            if (isUntrackedUnchanged(slot, palette, activeFloats, copy)) return false
            if (activeFloats > 0) {
                queue.writeBufferFloats(buffer, slot.toULong() * PALETTE_STRIDE_BYTES, palette, activeFloats)
                recordSlotCopy(slot, palette, activeFloats, copy)
            }
            slotRevisions[slot] = NO_PALETTE_REVISION
            slotFloatCounts[slot] = activeFloats
            return true
        }

        private fun isUntrackedUnchanged(slot: Int, palette: FloatArray, activeFloats: Int, copy: FloatArray?): Boolean =
            slotRevisions[slot] == NO_PALETTE_REVISION &&
                slotFloatCounts[slot] == activeFloats &&
                (activeFloats == 0 || (copy != null && copy.sameBitsAs(palette, activeFloats)))

        private fun recordSlotCopy(slot: Int, palette: FloatArray, activeFloats: Int, copy: FloatArray?) {
            val target = if (copy != null && copy.size >= activeFloats) {
                copy
            } else {
                FloatArray(activeFloats).also { slotCopies[slot] = it }
            }
            palette.copyInto(target, 0, 0, activeFloats)
        }
    }

    // Cached per pipeline object for the same reason Renderer's uniform bind groups are: an
    // "auto"-layout bind group is only valid against the exact pipeline layout it came from.
    private var bindGroup: GPUBindGroup? = null
    private var bindGroupPipeline: GPURenderPipeline? = null
    private val paletteTracker = PaletteSlotTracker(maxInstances)
    private val residentTints = ResidentFloatSlice()

    /** Palette-batch and tint buffer uploads made, for tests: unchanged static/idle skeletons skip upload. */
    internal var uploads = 0L
        private set

    /** Individual instance palette slots written to the GPU queue, for tests. */
    internal var slotUploads = 0L
        private set

    /**
     * Uploads this frame's joint palettes with every tint set to opaque white.
     *
     * @param palettes One palette per instance, up to [MAX_JOINTS] column-major matrices as flat
     * floats.
     * @throws IllegalArgumentException If there are more palettes than the instance ceiling, or a
     * palette exceeds [MAX_JOINTS] matrices.
     */
    fun update(palettes: List<FloatArray>) = update(palettes, null)

    /** Uploads index-aligned tints, defaulting to white when omitted. */
    fun update(palettes: List<FloatArray>, colors: List<Vec4>?) =
        update(palettes, colors, paletteRevisions = null, revisionOffset = 0)

    /**
     * Uploads changed per-instance joint palettes directly into the storage buffer (writing only
     * each palette's active floats, never unused trailing joint padding) and updates tints when
     * changed.
     */
    fun update(
        palettes: List<FloatArray>,
        colors: List<Vec4>?,
        paletteRevisions: LongArray?,
        revisionOffset: Int = 0,
    ) {
        val instanceCount = palettes.size
        require(instanceCount <= maxInstances) {
            "SkinnedInstanceBuffer received $instanceCount instances, exceeding maxInstances ($maxInstances)."
        }
        val tintCount = tintPacker.packSlice(colors, instanceCount, maxInstances)
        if (tintCount == 0 || instanceCount == 0) return
        val queue = graphicsDevice.wgpuContext.device.queue
        val slotsWritten = paletteTracker.uploadBatch(queue, buffer, palettes, paletteRevisions, revisionOffset)
        if (slotsWritten > 0) {
            slotUploads += slotsWritten
            uploads += 1
        }
        if (residentTints.uploadIfChanged(queue, buffer, paletteByteSize, tintPacker.buffer, tintCount)) {
            uploads += 1
        }
    }

    /**
     * Returns the single GPU storage buffer holding the palettes followed by the tints. It is
     * allocated once at construction and never replaced.
     */
    fun bufferRef(): GPUBuffer = buffer

    /** This buffer as [pipeline]'s joint-palette bind group, built once per pipeline object. */
    fun bindGroupFor(pipeline: GPURenderPipeline): GPUBindGroup {
        val cached = bindGroup
        if (cached != null && bindGroupPipeline === pipeline) return cached
        cached?.close()
        val created = graphicsDevice.wgpuContext.device.createBindGroupReleasingLayout(
            BindGroupDescriptor(
                layout = pipeline.getBindGroupLayout(PALETTE_GROUP),
                entries = listOf(
                    BindGroupEntry(binding = SkinnedInstanceLayout.PALETTE_BINDING.toUInt(), resource = BufferBinding(buffer = buffer, size = paletteByteSize)),
                    BindGroupEntry(binding = SkinnedInstanceLayout.TINT_BINDING.toUInt(), resource = BufferBinding(buffer = buffer, offset = paletteByteSize, size = tintByteSize)),
                ),
            ),
        )
        bindGroup = created
        bindGroupPipeline = pipeline
        bindGroupHandle = null
        return created
    }

    /** [bindGroupFor] as the shared render layer's opaque handle, cached the same way. */
    fun bindingFor(pipeline: GPURenderPipeline): WebGpuBindGroupHandle {
        val group = bindGroupFor(pipeline)
        return bindGroupHandle ?: WebGpuBindGroupHandle(group).also { bindGroupHandle = it }
    }

    /** Metadata-aware form used by render preparation. A malformed or custom pipeline that does
     * not declare the joint-palette group cannot accidentally request its layout. */
    fun bindingFor(pipeline: WebGpuPipelineHandle): WebGpuBindGroupHandle? {
        if (!pipeline.hasBindingGroup(PALETTE_GROUP.toInt())) return null
        return bindingFor(pipeline.pipeline)
    }

    private var bindGroupHandle: WebGpuBindGroupHandle? = null

    /**
     * Closes the GPU storage buffer. Call once, after the last frame that draws with it; bind
     * groups built from it become invalid.
     */
    fun destroy() {
        bindGroup?.close()
        bindGroup = null
        buffer.close()
    }

    /** Layout and capacity constants for the joint-palette storage buffer. */
    companion object {
        /** Alias of the engine-wide constant that also sizes the WGSL palette arrays. */
        const val MAX_JOINTS = com.awakekt.awake.render.renderer.MAX_JOINTS

        /** One fixed-size `JointPalette` struct: 64 `mat4` = 1024 floats = 4 KB per instance. */
        val FLOATS_PER_INSTANCE = SkinnedInstanceLayout.PALETTE_FLOATS

        private val PALETTE_STRIDE_BYTES = (FLOATS_PER_INSTANCE.toLong() * Float.SIZE_BYTES).toULong()
        private const val UNWRITTEN_SLOT_REVISION = Long.MIN_VALUE

        /** Same 256 (1 MB) default as Vulkan's `SkinnedInstanceBuffer` -- see its doc comment. */
        const val DEFAULT_MAX_INSTANCES = 256

        /** The shared semantic slot, currently `@group(3)` -- see [BindingLayout.Standard]. */
        val PALETTE_GROUP: UInt = BindingLayout.Standard
            .slot(BindingSemantic.JointPalette)
            .toUInt()
    }
}
