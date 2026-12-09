/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.pipeline

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.putFloats
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.passes.SHADOW_DEPTH_BIAS_CONSTANT
import com.awakekt.awake.render.passes.SHADOW_DEPTH_BIAS_SLOPE
import com.awakekt.awake.render.passes.uniforms.CascadePassUniformLayout
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.SHADOW_CASCADE_PASS_GROUP
import com.awakekt.awake.render.pipeline.BindingLayout
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.FRAME_UNIFORM_BINDING
import com.awakekt.awake.render.pipeline.FrontFace
import com.awakekt.awake.render.pipeline.GroupBindings
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.pipeline.ResourceBinding
import com.awakekt.awake.render.pipeline.ResourceKind
import com.awakekt.awake.render.pipeline.ShaderStage
import com.awakekt.awake.webgpu.device.GraphicsDevice
import com.awakekt.awake.webgpu.writeBufferFloats
import io.ygdrasil.webgpu.BindGroupDescriptor
import io.ygdrasil.webgpu.BindGroupEntry
import io.ygdrasil.webgpu.BufferBinding
import io.ygdrasil.webgpu.BufferDescriptor
import io.ygdrasil.webgpu.DepthStencilState
import io.ygdrasil.webgpu.FragmentState
import io.ygdrasil.webgpu.GPUBindGroupLayout
import io.ygdrasil.webgpu.GPUBuffer
import io.ygdrasil.webgpu.GPUBufferUsage
import io.ygdrasil.webgpu.GPUCompareFunction
import io.ygdrasil.webgpu.GPUCullMode
import io.ygdrasil.webgpu.GPUFrontFace
import io.ygdrasil.webgpu.GPURenderPipeline
import io.ygdrasil.webgpu.GPUTextureFormat
import io.ygdrasil.webgpu.GPUVertexFormat
import io.ygdrasil.webgpu.GPUVertexStepMode
import io.ygdrasil.webgpu.PrimitiveState
import io.ygdrasil.webgpu.RenderPipelineDescriptor
import io.ygdrasil.webgpu.ShaderModuleDescriptor
import io.ygdrasil.webgpu.StencilFaceState
import io.ygdrasil.webgpu.VertexAttribute
import io.ygdrasil.webgpu.VertexBufferLayout
import io.ygdrasil.webgpu.VertexState

/**
 * Colorless graphics pipeline for rendering into a `DepthTarget`: no fragment output, no color
 * attachment, a [depthFormat] depth attachment only. Takes the caller's shader and vertex layout, so what it
 * renders and from which viewpoint are the caller's business.
 */
class DepthOnlyPipeline internal constructor(
    spec: WebGpuDepthPipelineSpec,
) {
    private val graphicsDevice: GraphicsDevice = spec.graphicsDevice

    /**
     * The vertex layout this pipeline reads. A caster is drawn through it only when its mesh format
     * matches.
     */
    val vertexFormat: VertexFormat = spec.vertexFormat

    private val variant: PipelineVariant = spec.variant

    /**
     * Which triangle winding this pipeline treats as front-facing; it must agree with the winding
     * of the geometry it renders.
     */
    val frontFace: FrontFace = spec.frontFace

    /** The depth format of the target this pipeline draws into: its `DepthTarget.textureFormat`.
     * WebGPU rejects a pass whose attachment differs from the pipeline's (#1709). */
    val depthFormat: GPUTextureFormat = spec.depthFormat

    constructor(
        graphicsDevice: GraphicsDevice,
        shaderCode: ByteArray,
        vertexFormat: VertexFormat,
        vertexEntryPoint: String = "vertexMain",
        fragmentEntryPoint: String = "fragmentMain",
        cascadeCount: Int = 0,
        variant: PipelineVariant = PipelineVariant.Opaque,
        frontFace: FrontFace = FrontFace.CounterClockwise,
        bindingsByGroup: Map<Int, GroupBindings> = emptyMap(),
        bindingsMetadataAvailable: Boolean = false,
        groupZeroLayout: GPUBindGroupLayout? = null,
        shadowBias: Boolean = true,
        depthFormat: GPUTextureFormat = GPUTextureFormat.Depth32Float,
    ) : this(
        WebGpuDepthPipelineSpec(
            graphicsDevice = graphicsDevice,
            shaderCode = shaderCode,
            vertexFormat = vertexFormat,
            vertexEntryPoint = vertexEntryPoint,
            fragmentEntryPoint = fragmentEntryPoint,
            cascadeCount = cascadeCount,
            variant = variant,
            frontFace = frontFace,
            bindingsByGroup = bindingsByGroup,
            bindingsMetadataAvailable = bindingsMetadataAvailable,
            groupZeroLayout = groupZeroLayout,
            shadowBias = shadowBias,
            depthFormat = depthFormat,
            sharedCascadeBuffers = null,
        ),
    )

    /**
     * What this pipeline binds, group by group. A scene caster's material group always holds the
     * frame block's binding, read or not: one material group per draw serves the shadow, the
     * scene-depth and the mask pass, so their layouts have to be the same, and only a pass that
     * draws from the camera reads the frame's view-projection. A content caster keeps the group
     * its feature gave it.
     */
    private val groups: Map<Int, GroupBindings> =
        if (spec.groupZeroLayout == null) spec.bindingsByGroup.withFrameBlockInMaterialGroup() else spec.bindingsByGroup

    /** The colorless [depthFormat] render pipeline built from the caller's shader. */
    val pipeline: GPURenderPipeline

    /**
     * [pipeline] with its bind-group metadata, as the shared render layer's opaque handle. Group 0
     * is assumed present when no shader metadata was supplied, and otherwise only when the depth
     * shader declares it.
     */
    val handle: WebGpuPipelineHandle

    /** The [DepthPrePassFeature] that owns this pipeline, for O(1) ownership checks on pre-resolved draws. */
    internal var ownerFeature: DepthPrePassFeature? = null

    private val device = graphicsDevice.wgpuContext.device

    /** Whether this pipeline's shader declares the pass-scoped cascade block. `scene_depth`
     * renders once from the camera and declares none -- and asking wgpu for the layout of a group
     * a shader never declared aborts the process rather than returning an error. */
    val hasCascadeBlock: Boolean = spec.cascadeCount > 0 && SHADOW_CASCADE_PASS_GROUP in groups

    private val ownsCascadeBuffers: Boolean = hasCascadeBlock && spec.sharedCascadeBuffers == null

    /** One uniform buffer per declared cascade, shared across a depth pass when provided or owned
     * privately by standalone callers. */
    internal val cascadeUniforms: CascadeUniformBuffers? = if (!hasCascadeBlock) {
        null
    } else {
        spec.sharedCascadeBuffers ?: CascadeUniformBuffers(graphicsDevice, spec.cascadeCount)
    }

    private var cascadeBindGroupsBuilt = false
    private val cascadeBindGroups: List<WebGpuBindGroupHandle> by lazy {
        cascadeBindGroupsBuilt = true
        val buffers = cascadeUniforms?.buffers.orEmpty()
        buffers.map { buffer ->
            WebGpuBindGroupHandle(
                device.createBindGroupReleasingLayout(
                    BindGroupDescriptor(
                        layout = pipeline.getBindGroupLayout(SHADOW_CASCADE_PASS_GROUP.toUInt()),
                        entries = listOf(BindGroupEntry(binding = 0u, resource = BufferBinding(buffer = buffer))),
                    ),
                ),
            )
        }
    }

    private val materialBindGroups = mutableMapOf<GPUBuffer, WebGpuBindGroupHandle>()

    /** Groups [materialBinding] built, one per uniform buffer a caster brought: for tests (#1621). */
    internal var groupsCreated = 0L
        private set
    private val paletteBindGroups = mutableMapOf<GPUBuffer, WebGpuBindGroupHandle>()

    /** Rebinds a prepared draw's uniform buffer against this depth pipeline's own explicit layout.
     * WebGPU bind groups are pipeline-specific even when both groups contain one uniform buffer. */
    fun materialBinding(buffer: GPUBuffer): MaterialBinding? = materialBinding(buffer, wholeBlock = false)

    /**
     * As above. [wholeBlock] says [buffer] holds a single block that starts with the draw's MVP
     * rather than its model, so a pass that reads the frame's view-projection binds the identity
     * frame block for it. A buffer is one or the other for as long as it lives.
     */
    internal fun materialBinding(buffer: GPUBuffer, wholeBlock: Boolean): MaterialBinding? {
        if (!handle.hasBindingGroup(0)) return null
        return materialBindGroups.getOrPut(buffer) {
            groupsCreated += 1
            val frame = graphicsDevice.frameUniforms
            WebGpuBindGroupHandle(
                device.createBindGroupReleasingLayout(
                    BindGroupDescriptor(
                        layout = pipeline.getBindGroupLayout(0u),
                        entries = (groups[0]?.entries?.map { it.binding } ?: listOf(0)).map { binding ->
                            val source = when {
                                binding != FRAME_UNIFORM_BINDING -> buffer
                                wholeBlock -> frame.identityBuffer
                                else -> frame.buffer()
                            }
                            BindGroupEntry(binding = binding.toUInt(), resource = BufferBinding(buffer = source))
                        },
                    ),
                ),
            )
        }
    }

    /** Uses the material's textures with the prepared per-draw uniform buffer for keyed
     * alpha-tested depth variants. */
    fun materialBinding(
        material: com.awakekt.awake.webgpu.material.Material,
        uniformBuffer: GPUBuffer,
    ): MaterialBinding? {
        if (!handle.hasBindingGroup(0)) return null
        // This shader's own group 0, which may use fewer of the material's textures than a scene
        // pipeline declares; a group with more entries than its layout is invalid.
        val declared = groups[0] ?: GroupBindings.StandardMaterial
        return material.drawBindingFor(pipeline, uniformBuffer, declared, edges = false)
    }

    /**
     * Builds, once per [buffer], the joint-palette bind group for skinned casters.
     *
     * @param buffer The per-instance joint-palette storage buffer, bound at binding 0.
     * @return The cached bind group, or `null` when this depth shader declares no joint-palette
     * group.
     */
    fun paletteBinding(buffer: GPUBuffer): MaterialBinding? {
        val group = BindingLayout.Standard.slot(BindingSemantic.JointPalette)
        if (!handle.hasBindingGroup(group)) return null
        return paletteBindGroups.getOrPut(buffer) {
            WebGpuBindGroupHandle(
                device.createBindGroupReleasingLayout(
                    BindGroupDescriptor(
                        layout = pipeline.getBindGroupLayout(group.toUInt()),
                        entries = listOf(BindGroupEntry(binding = 0u, resource = BufferBinding(buffer = buffer))),
                    ),
                ),
            )
        }
    }

    /** [cascade]'s bind group, to bind at group 1 while rendering it. */
    fun cascadeBinding(cascade: Int): MaterialBinding = cascadeBindGroups[cascade]

    /**
     * Writes [viewProjection] as the matrix [cascade] renders with; a no-op without a block, and when
     * the buffer already holds it. A still frame draws its cascades with the matrices of the last
     * one, and each write builds a staging buffer: every cascade of every depth pipeline, every frame.
     */
    fun writeCascade(cascade: Int, viewProjection: Mat4) {
        cascadeUniforms?.writeCascade(cascade, viewProjection)
    }

    init {
        var initialized = false
        try {
            check(spec.bindingsMetadataAvailable) {
                "WebGPU DepthOnlyPipeline requires explicit shader binding metadata; " +
                    "declare bindingsByGroup on the shared depth shader definition."
            }
            val wgslSource = spec.shaderCode.decodeToString()
            val shaderModule = device.createShaderModule(ShaderModuleDescriptor(code = wgslSource))

            val vertexBuffers = mutableListOf<VertexBufferLayout>()
            if (vertexFormat.attributes.isNotEmpty()) {
                vertexBuffers += VertexBufferLayout(
                    arrayStride = vertexFormat.strideBytes.toULong(),
                    attributes = vertexFormat.entries.map { (attribute, offsetBytes) ->
                        VertexAttribute(
                            shaderLocation = attribute.location.toUInt(),
                            offset = offsetBytes.toULong(),
                            format = attribute.format.toGpuVertexFormat(),
                        )
                    },
                )
            }
            if (variant.instanced) {
                val firstLocation = (vertexFormat.attributes.maxOfOrNull { it.location } ?: -1) + 1
                vertexBuffers += VertexBufferLayout(
                    arrayStride = (4 * 4 * Float.SIZE_BYTES).toULong(),
                    stepMode = GPUVertexStepMode.Instance,
                    attributes = (0 until 4).map { row ->
                        VertexAttribute(
                            shaderLocation = (firstLocation + row).toUInt(),
                            offset = (row * 4 * Float.SIZE_BYTES).toULong(),
                            format = GPUVertexFormat.Float32x4,
                        )
                    },
                )
                if (variant.instanceAlpha) {
                    vertexBuffers += VertexBufferLayout(
                        arrayStride = (4 * Float.SIZE_BYTES).toULong(),
                        stepMode = GPUVertexStepMode.Instance,
                        attributes = listOf(
                            VertexAttribute(
                                shaderLocation = (firstLocation + 4).toUInt(),
                                offset = 0uL,
                                format = GPUVertexFormat.Float32x4,
                            ),
                        ),
                    )
                }
                if (variant.instanceFrame) {
                    vertexBuffers += VertexBufferLayout(
                        arrayStride = Float.SIZE_BYTES.toULong(),
                        stepMode = GPUVertexStepMode.Instance,
                        attributes = listOf(
                            VertexAttribute(
                                shaderLocation = (firstLocation + 5).toUInt(),
                                offset = 0uL,
                                format = GPUVertexFormat.Float32,
                            ),
                        ),
                    )
                }
            }

            val layout = device.createAwakePipelineLayout(groups, spec.groupZeroLayout)
            // The pipeline holds what it needs of the module and layout; their own handles end here.
            pipeline = try {
                device.createRenderPipeline(
                    RenderPipelineDescriptor(
                        layout = layout,
                        vertex = VertexState(
                            module = shaderModule,
                            entryPoint = spec.vertexEntryPoint,
                            buffers = vertexBuffers,
                        ),
                        fragment = FragmentState(
                            module = shaderModule,
                            entryPoint = spec.fragmentEntryPoint,
                            targets = emptyList(),
                        ),
                        primitive = PrimitiveState(
                            cullMode = GPUCullMode.None,
                            // Mesh geometry is authored counter-clockwise when viewed from its outward-facing side.
                            frontFace = when (frontFace) {
                                FrontFace.CounterClockwise -> GPUFrontFace.CCW
                                FrontFace.Clockwise -> GPUFrontFace.CW
                            },
                            // The light-space pass clamps depth where the device can, as Vulkan's twin
                            // does with depthClampEnable: a caster in front of a cascade's near plane is
                            // flattened onto it instead of clipped. Elsewhere the scene compiler pulls the
                            // near plane back instead (`GpuDrawPreparer.clampsShadowDepth`).
                            unclippedDepth = hasCascadeBlock && spec.shadowBias && graphicsDevice.unclippedDepth,
                        ),
                        // Bias only the cascade (light-space) pass -- same reasoning and constants as
                        // Vulkan's twin: the scene-depth pass feeds depth_fog, which reads raw depth.
                        depthStencil = DepthStencilState(
                            format = depthFormat,
                            depthWriteEnabled = true,
                            depthCompare = GPUCompareFunction.LessEqual,
                            stencilFront = StencilFaceState(),
                            stencilBack = StencilFaceState(),
                            depthBias = if (hasCascadeBlock && spec.shadowBias) SHADOW_DEPTH_BIAS_CONSTANT.toInt() else 0,
                            depthBiasSlopeScale = if (hasCascadeBlock && spec.shadowBias) SHADOW_DEPTH_BIAS_SLOPE else 0f,
                        ),
                    ),
                )
            } finally {
                layout.close()
                shaderModule.close()
            }
            handle = WebGpuPipelineHandle(
                pipeline,
                hasGroupZeroBindings = !spec.bindingsMetadataAvailable || 0 in groups,
                bindingsByGroup = groups,
                depthOwner = this,
            )
            initialized = true
        } finally {
            if (!initialized && ownsCascadeBuffers) cascadeUniforms?.destroy()
        }
    }

    /** Closes the cached bind groups, then owned per-cascade uniform buffers, then the pipeline. */
    fun destroy() {
        if (cascadeBindGroupsBuilt) cascadeBindGroups.forEach { it.bindGroup.close() }
        materialBindGroups.values.forEach { it.bindGroup.close() }
        paletteBindGroups.values.forEach { it.bindGroup.close() }
        materialBindGroups.clear()
        paletteBindGroups.clear()
        if (ownsCascadeBuffers) cascadeUniforms?.destroy()
        pipeline.close()
    }
}

/** Configuration for constructing an internal WebGPU [DepthOnlyPipeline] with optional shared cascades. */
internal class WebGpuDepthPipelineSpec(
    val graphicsDevice: GraphicsDevice,
    val shaderCode: ByteArray,
    val vertexFormat: VertexFormat,
    val vertexEntryPoint: String = "vertexMain",
    val fragmentEntryPoint: String = "fragmentMain",
    val cascadeCount: Int = 0,
    val variant: PipelineVariant = PipelineVariant.Opaque,
    val frontFace: FrontFace = FrontFace.CounterClockwise,
    val bindingsByGroup: Map<Int, GroupBindings> = emptyMap(),
    val bindingsMetadataAvailable: Boolean = false,
    val groupZeroLayout: GPUBindGroupLayout? = null,
    val shadowBias: Boolean = true,
    val depthFormat: GPUTextureFormat = GPUTextureFormat.Depth32Float,
    val sharedCascadeBuffers: CascadeUniformBuffers? = null,
)

/**
 * Pass-scoped cascade uniform buffers shared across every [DepthOnlyPipeline] in a depth pass so
 * one `queue.writeBuffer` upload per active cascade serves all caster variants.
 */
internal class CascadeUniformBuffers(
    graphicsDevice: GraphicsDevice,
    val cascadeCount: Int,
) {
    private val device = graphicsDevice.wgpuContext.device

    val buffers: List<GPUBuffer> = List(cascadeCount) {
        device.createBuffer(
            BufferDescriptor(
                size = (CascadePassUniformLayout.total * Float.SIZE_BYTES).toULong(),
                usage = GPUBufferUsage.Uniform or GPUBufferUsage.CopyDst,
            ),
        )
    }

    // What each cascade's buffer holds, so a matrix it already holds is not written again.
    private val cascadeWritten = Array(cascadeCount) { FloatArray(CascadePassUniformLayout.total) }
    private val cascadeHolds = BooleanArray(cascadeCount)

    /** Actual `writeBufferFloats` uploads issued over this buffer set's lifetime, for tests. */
    var writes: Long = 0L
        private set

    fun writeCascade(cascade: Int, viewProjection: Mat4) {
        val buffer = buffers.getOrNull(cascade) ?: return
        val data = viewProjection.data
        val written = cascadeWritten[cascade]
        if (cascadeHolds[cascade] && floatsBitEqual(data, written)) return
        written.putFloats(0, data)
        cascadeHolds[cascade] = true
        writes += 1L
        device.queue.writeBufferFloats(buffer, 0uL, data)
    }

    fun destroy() {
        buffers.forEach { it.close() }
    }
}

private fun floatsBitEqual(a: FloatArray, b: FloatArray): Boolean {
    if (a.size != b.size) return false
    var index = 0
    while (index < a.size && a[index].toRawBits() == b[index].toRawBits()) index += 1
    return index == a.size
}

/** [this] with the frame block's binding in group 0, where group 0 exists and lacks it. */
private fun Map<Int, GroupBindings>.withFrameBlockInMaterialGroup(): Map<Int, GroupBindings> {
    val material = this[0]?.takeIf { it.at(FRAME_UNIFORM_BINDING) == null } ?: return this
    val frame = ResourceBinding(
        binding = FRAME_UNIFORM_BINDING,
        kind = ResourceKind.UniformBuffer,
        stages = setOf(ShaderStage.Vertex),
        minBindingSize = (MaterialUniformLayouts.Frame.total * Float.SIZE_BYTES).toLong(),
    )
    return this + (0 to GroupBindings(material.entries + frame))
}
