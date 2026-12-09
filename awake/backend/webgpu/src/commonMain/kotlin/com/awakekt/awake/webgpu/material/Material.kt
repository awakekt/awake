/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.material

import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.pipeline.GroupBindings
import com.awakekt.awake.render.pipeline.ResourceKind
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.pipeline.WebGpuBindGroupHandle
import com.awakekt.awake.webgpu.pipeline.WebGpuPipelineHandle
import com.awakekt.awake.webgpu.pipeline.createBindGroupReleasingLayout
import com.awakekt.awake.webgpu.renderer.uniformBufferAt
import com.awakekt.awake.webgpu.texture.OffscreenRenderTarget
import com.awakekt.awake.webgpu.texture.Texture
import com.awakekt.awake.webgpu.writeBufferFloats
import io.ygdrasil.webgpu.BindGroupDescriptor
import io.ygdrasil.webgpu.BindGroupEntry
import io.ygdrasil.webgpu.BufferBinding
import io.ygdrasil.webgpu.BufferDescriptor
import io.ygdrasil.webgpu.GPUBindGroup
import io.ygdrasil.webgpu.GPUBuffer
import io.ygdrasil.webgpu.GPUBufferUsage
import io.ygdrasil.webgpu.GPURenderPipeline
import io.ygdrasil.webgpu.GPUSampler
import io.ygdrasil.webgpu.GPUTextureView
import com.awakekt.awake.render.material.Material as RenderMaterial

/**
 * Two unrelated cases share this type, matching the shared `Renderer.createMaterial` contract:
 * a UI-compositing material ([createResourcesFromRenderTarget], sampled by
 * [com.awakekt.awake.webgpu.ui.UiTextureRenderPipeline], which owns its own bind
 * groups) and a 3D packet material with a real base-color texture ([createResources]),
 * which owns the uniform buffer + bind group `textured.wgsl` declares.
 *
 * Unlike Vulkan's descriptor set (host-side writable, so one set can be rewritten per draw),
 * a `GPUBindGroup` is immutable once created -- so `bindGroup` is built once, lazily, against
 * the pipeline this material is first drawn through.
 */
class Material(
    private val graphicsDevice: GraphicsDevice,
    /** Declared ABI size used by transitional packet preparation to select shared writers. */
    val uniformFloatCount: Int = UniformFields.DefaultMaterial.total,
    /** What this material's bind group declares. Defaults to the glTF metallic-roughness shape
     * every material had before the declaration existed. Unlike Vulkan, the *layout* still comes
     * from the shader via `getBindGroupLayout`; this decides the entries written against it. */
    private val bindings: GroupBindings = GroupBindings.StandardMaterial,
) : RenderMaterial {
    private val device = graphicsDevice.wgpuContext.device
    internal var onDestroy: (() -> Unit)? = null
    private var destroyed = false

    /** Bitmask of optional PBR maps bound on this material beyond baseColor. */
    override var pbrChannelMask: Int = PbrChannelMask.ALL
        internal set

    /** Sampled textures past the base-color one, in binding order -- [pbrTextures] fills them
     * positionally, the same rule Vulkan's `PBR_TEXTURE_BINDINGS` applies to its own writes. */
    private val pbrBindings = materialPbrBindings(bindings)

    /**
     * The view a UI pass samples when it draws this material as an image: the render target's
     * colour view, or the uploaded texture's view. `null` until [createResources] or
     * [createResourcesFromRenderTarget] runs.
     */
    var previewTextureView: GPUTextureView? = null
        private set

    /** The sampler paired with [previewTextureView], with the same lifetime and `null` rules. */
    var previewSampler: GPUSampler? = null
        internal set

    /** The render target [previewTextureView] shows, if this material was built from one. */
    internal var sourceTarget: OffscreenRenderTarget? = null

    /**
     * Whether a UI pass can still sample this material: neither it nor its render target has been
     * destroyed. UI staged by `drawUi` is recorded at the next `draw`, so either can go in between.
     */
    internal val isSampleable: Boolean
        get() = previewTextureView != null && sourceTarget?.isDestroyed != true

    internal var texture: Texture? = null
        private set
    private var pbrTextures: List<Texture> = emptyList()
    private var uniformBuffer: GPUBuffer? = null

    /** Bind-group layouts belong to one concrete pipeline object; a material may be drawn
     * through several pipeline variants, so each variant needs its own compatible bind group. */
    internal val bindGroups = HashMap<GPURenderPipeline, GPUBindGroup>()
    internal val drawBindGroups = HashMap<GPURenderPipeline, HashMap<GPUBuffer, WebGpuBindGroupHandle>>()

    /** Per-draw groups this material created, over its life: a warm frame creates none (#1621). */
    internal var drawGroupsCreated = 0L
        private set

    /** Scoped to the UI-compositing case -- see this class's own doc comment. */
    fun createResourcesFromRenderTarget(textureView: GPUTextureView, sampler: GPUSampler) {
        previewTextureView = textureView
        previewSampler = sampler
        ownedSampler = sampler
    }

    /** The sampler made for this material's render target, which it closes in [destroy]. */
    private var ownedSampler: GPUSampler? = null

    /** The 3D packet material case: keeps [texture] plus [pbr] (metallicRoughness,
     * normal, occlusion, emissive -- in `textured.wgsl`'s binding 5-8 order, each a neutral
     * 1x1 stand-in when the material has no such map) and allocates this material's own
     * uniform buffer sized by [uniformFloatCount]. The bind group itself waits for
     * [bindGroupFor]: its layout comes from the pipeline, which this class never sees. */
    fun createResources(texture: Texture, pbr: List<Texture>) {
        this.texture = texture
        pbrTextures = pbr
        // The UI pass samples materials through these, so an uploaded image draws as a UI texture
        // the same way a render target does.
        previewTextureView = texture.view
        previewSampler = texture.sampler
        uniformBuffer = device.createBuffer(
            BufferDescriptor(
                size = (uniformFloatCount * Float.SIZE_BYTES).toULong(),
                usage = GPUBufferUsage.Uniform or GPUBufferUsage.CopyDst,
            ),
        )
    }

    /** The sampler generation the cached groups were built at; see [refreshSamplers]. */
    internal var samplerGeneration = graphicsDevice.samplerGeneration

    /** Times [refreshSamplers] dropped the cached groups, for tests. */
    internal var samplerRebuilds = 0

    /** The device whose sampler generation [refreshSamplers] reads. */
    internal val samplerDevice: GraphicsDevice get() = graphicsDevice

    /** The base colour texture, then the four PBR maps, once [createResources] has run: for parity tests. */
    internal val sampledTextures: List<Texture> get() = listOfNotNull(texture) + pbrTextures

    /** True once [createResources] has run -- a `PositionNormalColorUv` draw call whose
     * material has no texture can't be drawn through `textured.wgsl` at all. */
    val hasTexture: Boolean get() = texture != null

    /** Builds (once per pipeline) this material's bind group from [bindings] -- against [pipeline]'s group-0
     * layout, then reuses it every frame. For the default declaration that is exactly what this
     * used to hardcode: uniform, base-color view, sampler, then the four PBR views at 5-8, all
     * sampled through the base-color sampler as `textured.wgsl` expects.
     *
     * WebGPU validates entries against the shader-derived layout, so a declaration that does not
     * match the shader fails here rather than rendering something wrong.
     */
    fun bindGroupFor(pipeline: GPURenderPipeline, pipelineBindings: GroupBindings = bindings): GPUBindGroup = refreshSamplers().let {
        bindGroups.getOrPut(pipeline) {
            device.createBindGroupReleasingLayout(
                BindGroupDescriptor(
                    layout = pipeline.getBindGroupLayout(0u),
                    entries = bindGroupEntries(pipelineBindings),
                ),
            )
        }
    }

    /** Builds a pipeline-compatible material group using a caller-owned per-draw uniform buffer.
     * Depth variants need the material's sampled textures and the prepared draw packet's
     * transform/material payload in the same group. */
    fun bindGroupFor(
        pipeline: GPURenderPipeline,
        uniformBuffer: GPUBuffer,
        pipelineBindings: GroupBindings = bindings,
    ): GPUBindGroup = drawBindingFor(pipeline, uniformBuffer, pipelineBindings, edges = false).bindGroup

    /**
     * Cached [WebGpuBindGroupHandle] for a caller-owned per-draw [uniformBuffer], avoiding a
     * per-draw wrapper allocation on textured draws. All four arguments are required so Kotlin/Wasm
     * hot paths never pay the default-parameter dispatch penalty.
     */
    internal fun drawBindingFor(
        pipeline: GPURenderPipeline,
        uniformBuffer: GPUBuffer,
        pipelineBindings: GroupBindings,
        edges: Boolean,
    ): WebGpuBindGroupHandle {
        refreshSamplers()
        var byBuffer = drawBindGroups[pipeline]
        if (byBuffer == null) {
            byBuffer = HashMap()
            drawBindGroups[pipeline] = byBuffer
        }
        var handle = byBuffer[uniformBuffer]
        if (handle == null) {
            drawGroupsCreated += 1
            handle = WebGpuBindGroupHandle(
                device.createBindGroupReleasingLayout(
                    BindGroupDescriptor(
                        layout = pipeline.getBindGroupLayout(0u),
                        entries = bindGroupEntries(pipelineBindings, uniformBuffer, edges),
                    ),
                ),
            )
            byBuffer[uniformBuffer] = handle
        }
        return handle
    }

    private fun bindGroupEntries(
        declaredBindings: GroupBindings,
        drawUniformBuffer: GPUBuffer? = null,
        edges: Boolean = false,
    ): List<BindGroupEntry> {
        val declaredPbrBindings = materialPbrBindings(declaredBindings)
        require(pbrTextures.size >= declaredPbrBindings.size) {
            "Declaration needs ${declaredPbrBindings.size} sampled textures past the base-color one " +
                "(bindings $declaredPbrBindings) but createResources supplied ${pbrTextures.size}."
        }
        return declaredBindings.entries.map { entry ->
            val resource = when (entry.kind) {
                ResourceKind.UniformBuffer -> BufferBinding(
                    buffer = graphicsDevice.uniformBufferAt(entry.binding, drawUniformBuffer ?: requireUniformBuffer(), edges),
                )
                ResourceKind.Sampler -> requireTexture().sampler
                ResourceKind.SampledTexture ->
                    if (entry.binding == BASE_COLOR_IMAGE_BINDING) {
                        requireTexture().view
                    } else {
                        pbrTextures[pbrIndexOf(entry.binding, declaredPbrBindings)].view
                    }
                // No material-side source for one yet -- a joint palette is a storage buffer, but
                // it is bound at its own group, never here. See D28's plan doc.
                ResourceKind.StorageBuffer -> error(
                    "Binding ${entry.binding} declares a storage buffer, which a Material " +
                        "cannot supply.",
                )
            }
            BindGroupEntry(binding = entry.binding.toUInt(), resource = resource)
        }
    }

    /** [bindGroupFor] as the shared render layer's opaque handle, cached per pipeline too. */
    fun bindingFor(pipeline: WebGpuPipelineHandle): WebGpuBindGroupHandle {
        refreshSamplers()
        return bindGroupHandles.getOrPut(pipeline.pipeline) {
            WebGpuBindGroupHandle(bindGroupFor(pipeline.pipeline, pipeline.bindingsByGroup[0] ?: pipeline.materialBindings ?: bindings))
        }
    }

    internal val bindGroupHandles = HashMap<GPURenderPipeline, WebGpuBindGroupHandle>()

    /** Writes this material's whole `Uniforms` block, not just its MVP -- callers pass the
     * concatenated field list their shader declares. Like every other `queue.writeBuffer` on this
     * backend this is queue-scheduled, not interleaved into the encoder -- so two draw calls
     * sharing ONE material within a frame would both see the last write (see `Renderer`'s own
     * class doc comment for the same ceiling on the shared uniform buffer). */
    override fun updateUniformBuffer(uniformFloats: FloatArray) {
        // Same check Vulkan's Material.updateUniformBuffer has -- catches an oversized write
        // here, in Kotlin, instead of writeBuffer silently overrunning the GPU buffer (WebGPU
        // has no equivalent of Vulkan's vkMapMemory validation error to catch it for us).
        require(uniformFloats.size <= uniformFloatCount) {
            "Uniform write of ${uniformFloats.size} floats overflows this Material's " +
                "$uniformFloatCount-float buffer -- createMaterial(uniformFloatCount = ...) " +
                "was sized for a smaller layout than what's actually being written."
        }
        device.queue.writeBufferFloats(requireUniformBuffer(), 0uL, uniformFloats)
    }

    /** Must be safe to call unconditionally (every `AppLifecycle.dispose` calls it regardless of which
     * of the two cases above the material was built for). Closes the bind groups, the uniform
     * buffer and a render-target material's sampler: a browser collects them anyway, wgpu-native
     * keeps each until released. The [texture] itself is owned by `Renderer` (which created it),
     * same as Vulkan, and so is the render target whose view this material samples. */
    override fun destroy() {
        if (destroyed) return
        destroyed = true
        previewTextureView = null
        previewSampler = null
        sourceTarget = null
        bindGroups.values.forEach(GPUBindGroup::close)
        drawBindGroups.values.forEach { groups -> groups.values.forEach { it.bindGroup.close() } }
        ownedSampler?.close()
        ownedSampler = null
        uniformBuffer?.close()
        uniformBuffer = null
        bindGroups.clear()
        drawBindGroups.clear()
        bindGroupHandles.clear()
        texture = null
        pbrTextures = emptyList()
        val release = onDestroy
        onDestroy = null
        release?.invoke()
    }

    private companion object {
        /** `textured.wgsl`'s base-color image. Its sampler at 2 serves every other sampled
         * texture in the group, which is why the PBR maps declare no sampler of their own. */
        const val BASE_COLOR_IMAGE_BINDING = 1
    }

    private fun requireTexture(): Texture = requireNotNull(texture) {
        "Material has no texture -- was it built via createMaterial(texture = ...)?"
    }

    private fun requireUniformBuffer(): GPUBuffer = requireNotNull(uniformBuffer) {
        "Material has no uniform buffer -- was it built via createMaterial(texture = ...)?"
    }
}

/** Sampled textures past the base-color one at binding 1, in binding order. Extracted so the
 * positional mapping onto `createResources`' PBR list can be asserted without a GPU device --
 * it is the one part of the entry list that is not a one-to-one lookup. */

/**
 * Which of a material's four PBR textures [binding] samples: bindings 5 to 8 are metallic-roughness,
 * normal, occlusion and emissive by number, as on Vulkan, so a shader may declare only the ones it
 * samples, as skinned_textured declares only emissive (#1829). Any other sampled texture past the base
 * colour, such as the celestial shader's second image, takes the next one in declared order.
 */
internal fun pbrIndexOf(binding: Int, declaredPbrBindings: List<Int>): Int =
    if (binding in FIRST_PBR_BINDING until FIRST_PBR_BINDING + PBR_MAP_COUNT) binding - FIRST_PBR_BINDING else declaredPbrBindings.indexOf(binding)

private const val FIRST_PBR_BINDING = 5
private const val PBR_MAP_COUNT = 4

internal fun materialPbrBindings(bindings: GroupBindings): List<Int> =
    bindings.entries
        .filter { it.kind == ResourceKind.SampledTexture && it.binding > 1 }
        .map { it.binding }
        .sorted()

/** Closes the per-draw groups built for [buffer], whose slot a draw of this material gave back (#1621). */
internal fun Material.dropDrawGroups(buffer: GPUBuffer) {
    val iterator = drawBindGroups.values.iterator()
    while (iterator.hasNext()) {
        val groups = iterator.next()
        groups.remove(buffer)?.bindGroup?.close()
        if (groups.isEmpty()) iterator.remove()
    }
}
