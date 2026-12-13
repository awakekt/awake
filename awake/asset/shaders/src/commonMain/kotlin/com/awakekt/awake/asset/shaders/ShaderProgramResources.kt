/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaders

import com.awakekt.awake.asset.shaderdsl.AslShaderDefinition
import com.awakekt.awake.asset.shaderdsl.bindingsByGroup
import com.awakekt.awake.core.host.readResourceBytes
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.render.pipeline.GroupBindings
import com.awakekt.awake.render.pipeline.ShaderSource

/** Programmable GPU pipeline stage. */
enum class ShaderStage {
    /** Vertex shader stage processing mesh geometry attributes. */
    VERTEX,

    /** Fragment (pixel) shader stage computing surface shading and colors. */
    FRAGMENT,

    /** General-purpose compute shader stage. */
    COMPUTE,
}

/** Resolves [this] to raw bytes -- [ShaderSource.ResourcePath] reads from disk/assets via
 * [readResourceBytes] (hence `suspend`), the other two variants already have bytes in hand. */
suspend fun ShaderSource.resolveBytes(): ByteArray = when (this) {
    is ShaderSource.ResourcePath -> readResourceBytes(path)
    is ShaderSource.PrecompiledBinary -> bytes
    is ShaderSource.InlineText -> sourceCode.encodeToByteArray()
}

/**
 * One backend's shader stages, keyed by [ShaderStage] -- [graphics] is the shape every real
 * pipeline in this engine uses today (vertex + fragment); [compute] exists for a future compute
 * pipeline (none exist yet, see this module's own doc comment) but costs nothing to keep.
 *
 * @property stages Map of pipeline stages to their corresponding shader sources.
 * @property bindingsByGroup Statically used resource ABI, carried from ASL into pipeline creation.
 * @property bindingsMetadataAvailable Whether [bindingsByGroup] is authoritative, including an explicitly empty layout.
 */
class ShaderStages private constructor(
    /** Map of pipeline stages to their corresponding shader sources. */
    val stages: Map<ShaderStage, ShaderSource>,
    /** Statically used resource ABI, carried from ASL into pipeline creation. */
    val bindingsByGroup: Map<Int, GroupBindings> = emptyMap(),
    /** Whether [bindingsByGroup] is authoritative, including an explicitly empty layout. */
    val bindingsMetadataAvailable: Boolean = false,
) {
    /**
     * Looks up the shader source for the specified pipeline [stage], or `null` if absent.
     *
     * @param stage Pipeline stage to look up.
     * @return Corresponding [ShaderSource], or `null` if not configured.
     */
    operator fun get(stage: ShaderStage): ShaderSource? = stages[stage]

    /** Factory functions for building [ShaderStages] collections. */
    companion object {
        /**
         * Creates a graphics pipeline stage pair (vertex and fragment) with metadata.
         *
         * @param vertex Vertex stage shader source.
         * @param fragment Fragment stage shader source.
         * @param bindingsByGroup Statically analyzed group binding layouts.
         * @return Configured [ShaderStages] for a graphics pipeline.
         */
        fun graphics(
            vertex: ShaderSource,
            fragment: ShaderSource,
            bindingsByGroup: Map<Int, GroupBindings>,
        ) = ShaderStages(
            mapOf(ShaderStage.VERTEX to vertex, ShaderStage.FRAGMENT to fragment),
            bindingsByGroup,
            bindingsMetadataAvailable = true,
        )

        /**
         * Creates a compute pipeline stage set.
         *
         * @param compute Compute stage shader source.
         * @return Configured [ShaderStages] for a compute pipeline.
         */
        fun compute(compute: ShaderSource) = ShaderStages(
            mapOf(ShaderStage.COMPUTE to compute),
        )
    }
}

/** A shader program described once per backend -- [vulkan]/[webGpu] each resolve independently
 * (Vulkan wants separate `.vert.spv`/`.frag.spv` files, WebGPU wants one `.wgsl` file read for
 * both stages), so a caller building an `AwakeApplication` for either backend just reads its own
 * half; the other is never touched.
 *
 * [solidOpaque] optionally carries a discard-free companion shader set with the exact same
 * bindings and vertex layout so opaque draws without alpha masking or dither fade keep hardware
 * Early-Z and Forward Pixel Kill active on mobile tile GPUs. */
data class ShaderSet(
    val vulkan: ShaderStages,
    val webGpu: ShaderStages,
    val solidOpaque: ShaderSet? = null,
) {
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(vulkan: ShaderStages, webGpu: ShaderStages) : this(vulkan, webGpu, null)

    /** Binary-compatible copy before [solidOpaque]. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(vulkan: ShaderStages = this.vulkan, webGpu: ShaderStages = this.webGpu): ShaderSet =
        ShaderSet(vulkan, webGpu, solidOpaque)
}

/** Attaches a discard-free [solid] companion shader set to this shader set. */
fun ShaderSet.withSolidOpaque(solid: ShaderSet): ShaderSet = copy(solidOpaque = solid)

/** Escape hatch for a shader whose two backends genuinely need different stage sources (not just
 * different file paths under the same naming convention -- see [shaderSet] below for that common
 * case). */
fun shaderSet(
    vulkan: ShaderStages,
    webGpu: ShaderStages,
): ShaderSet = ShaderSet(
    vulkan = vulkan,
    webGpu = webGpu,
)

/** One [directory]/[name]-derived [ShaderStages] -- [vertexFile]/[fragmentFile] are the same
 * string for a backend whose stages share one file (WebGPU's `.wgsl`), different strings for a
 * backend with separate per-stage files (Vulkan's `.vert.spv`/`.frag.spv`). The only thing that
 * varies per backend in [shaderSet] below is these file names -- everything else (the
 * `ResourcePath`/entry-point shape) is written here exactly once. Binding metadata is supplied
 * by the caller because resource contents are intentionally not parsed in common code. */
private fun conventionStages(
    directory: String,
    vertexFile: String,
    fragmentFile: String,
    bindingsByGroup: Map<Int, GroupBindings>,
): ShaderStages =
    ShaderStages.graphics(
        vertex = ShaderSource.ResourcePath("$directory/$vertexFile", entryPoint = "vertexMain"),
        fragment = ShaderSource.ResourcePath("$directory/$fragmentFile", entryPoint = "fragmentMain"),
        bindingsByGroup = bindingsByGroup,
    )

/** The common case: a shader named [name] follows this engine's fixed file-naming convention on
 * both backends (`assets/shader/vulkan/$name.wgsl`, `assets/shader/webgpu/$name.wgsl`), so a
 * caller names it and declares [bindingsByGroup] once. No directory override params -- confirmed via a full-repo audit
 * that zero call sites have ever needed one; a shader whose stages genuinely don't fit this
 * convention uses the [shaderSet] escape hatch above instead of bending this one.
 *
 * Both halves name WGSL. Vulkan ships source rather than SPIR-V because `VulkanShaderResolver`
 * compiles it through the in-process naga binding and caches per path, which costs one compile
 * per shader at load and keeps a single naga in the repo instead of two to hold in lockstep. */
fun shaderSet(
    name: String,
    bindingsByGroup: Map<Int, GroupBindings>,
): ShaderSet = ShaderSet(
    vulkan = conventionStages("assets/shader/vulkan", "$name.wgsl", "$name.wgsl", bindingsByGroup),
    webGpu = conventionStages("assets/shader/webgpu", "$name.wgsl", "$name.wgsl", bindingsByGroup),
)

/**
 * [definition]'s WGSL for both backends, carried in memory rather than loaded.
 *
 * The same shape [shaderSet] produces, minus the file: nothing has to sync a resource into each
 * app's per-platform tree, so this works identically on iOS and wasm, whose loaders cannot see a
 * library's own resources. `emitWgsl()` is called once per set, at construction.
 */
fun aslShaderSet(definition: AslShaderDefinition): ShaderSet {
    val stages = definition.graphicsStages()
    return ShaderSet(vulkan = stages, webGpu = stages)
}

/**
 * A shader set built once per backend, with that backend's [ClipSpace] in scope.
 *
 * The convention a shader is compiled against is not a property of the shader -- it is a property
 * of the backend rendering it, and it decides real code: whether an NDC coordinate becomes a
 * texture UV directly or flipped (see `ndcToUv`). Handing the definition its clip space removes
 * the step where somebody has to remember to thread a flag through, which is the step `lit_shadow`
 * skipped while `depth_fog` next door did not.
 *
 * The two emitted sources are usually identical, because [build] never consulted its argument.
 * Both backends are then handed the same [ShaderStages]: a shader's source lives as long as its
 * pipeline, and a second copy of the same text is memory a phone browser does not have to spare.
 */
fun aslShaderSet(build: (ClipSpace) -> AslShaderDefinition): ShaderSet {
    val vulkan = build(ClipSpace.Vulkan).graphicsStages()
    val webGpu = build(ClipSpace.WebGpu).graphicsStages()
    val same = webGpu.stages == vulkan.stages && webGpu.bindingsByGroup == vulkan.bindingsByGroup
    return ShaderSet(vulkan = vulkan, webGpu = if (same) vulkan else webGpu)
}

/** One emitted WGSL source, addressed by both entry points. */
private fun AslShaderDefinition.graphicsStages(): ShaderStages {
    val wgsl = emitWgsl()
    return ShaderStages.graphics(
        vertex = ShaderSource.InlineText(wgsl, entryPoint = "vertexMain"),
        fragment = ShaderSource.InlineText(wgsl, entryPoint = "fragmentMain"),
        bindingsByGroup = bindingsByGroup(),
    )
}
