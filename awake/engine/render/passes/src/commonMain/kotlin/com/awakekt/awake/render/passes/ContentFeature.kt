/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.pipeline.PipelineSpec
import com.awakekt.awake.render.pipeline.ResourceKind
import com.awakekt.awake.render.texture.GpuImageSource
import com.awakekt.awake.render.texture.TextureAsset

/**
 * A scene-pass feature an app opts into: what pipeline it needs, and what to do with it.
 *
 * One shared type, not one per backend. The two it replaces (`VulkanContentFeature` and
 * `WebGpuContentFeature`) each handed a feature its own backend's device and swapchain so the
 * feature could build a pipeline by hand -- which meant every content feature was written twice.
 * A feature now *declares* a [PipelineSpec] and the engine's existing `PipelineRegistry` builds
 * it, so nothing here names a backend.
 *
 * [build] receives what the registry produced: the pipeline as an opaque [PipelineHandle], and
 * its own [UniformBlock] (non-null because [spec] must declare `uniforms` -- a content feature
 * has no per-draw material to read them from).
 *
 * [textures] needs no addition to that signature. [UniformBlock.binding] already answers with
 * the whole descriptor set or bind group, not just the buffer inside it, so a texture the
 * backend wrote into that same group is bound by the call a feature already makes.
 *
 * [geometry] does, and that is the honest difference: a vertex buffer is not in the descriptor
 * set, so nothing a feature already holds can reach it. A feature that declares one receives the
 * uploaded [ContentGeometry] as [build]'s third argument; a vertex-less feature receives null and
 * ignores it, which is every feature the sky's shape covers.
 *
 * @property name Identifies this feature's pipeline in the registry and in logs. Two features
 * sharing a name is a collision, not a merge.
 * @property spec The pipeline this feature needs, including the uniform layout it owns.
 * @property textures Pixel data for each sampled-texture binding [spec] declares, keyed by
 * binding index. Shape and bindings are fixed at construction; opted-in base-level images can
 * receive regions through [textureUpdates]. A binding declared `arrayed` takes a multi-layer
 * [TextureAsset]; a single-layer one there is rejected rather than left to the GPU to catch.
 * @param geometry Eagerly supplied mesh uploaded once with the feature, or null when omitted or supplied lazily via [geometryProvider].
 * @property paint Which side of the scene's geometry this feature draws on. A sky draws before
 * it; anything reading [com.awakekt.awake.render.pipeline.BindingSemantic.SceneDepth]
 * to cover what is already there -- fog, water, soft particles -- draws after.
 * @property samplesSceneDepth Whether this feature's pipeline declares the scene-depth group. A
 * declaration, not a request: the pass itself is opted into by `RenderPlan.sceneDepthShaderSet`,
 * and a feature that sets this without the plan supplying that pass gets an empty layout at the
 * slot and samples nothing. Needed because a Vulkan pipeline's set layouts are positional and
 * fixed at creation, so the engine has to know before it compiles the pipeline.
 * @property depth The pipeline this feature's geometry casts into the engine's depth pass with,
 * or null when it casts nothing. Built over [spec]'s own group, so it reads the same uniform block
 * and textures and must share [spec]'s vertex format and uniform layout; its shader declares only
 * the group-0 bindings it reads. The feature [build] returns must then be a [ContentDepthSource].
 * @property textureUpdates Optional frame-slot journal for mutable base-level images.
 * @property samplerTextures Sampler binding to image binding for independent filtering.
 * @property samplesMask Whether this feature's pipeline declares the mask group,
 * [com.awakekt.awake.render.pipeline.BindingSemantic.MaskDepth]. A declaration like
 * [samplesSceneDepth]: the pass is opted into by `RenderPlan.maskShaderSet`.
 * @property images Decoded images for sampled-texture bindings [textures] leaves out, keyed by binding
 * index: single 2D images a backend uploads `Linear`, with a full mip chain, as a [TextureAsset] of
 * the same pixels would be. A browser's WebGPU copies them on the GPU without reading them back
 * (awakekt/awake#1184); every other backend uploads [GpuImageSource.readRgba8]. They take no
 * [textureUpdates]. Every declared binding is in exactly one of [textures] and [images].
 * @property alternateSpec Optional second pipeline spec sharing [spec]'s group-0 uniform and texture
 * layout (such as a discard-free terrain core-ring pipeline or a Fast-tier procedural shader).
 * @property buildWithAlternate Optional builder receiving both [spec]'s pipeline and [alternateSpec]'s
 * compiled pipeline when present; defaults to delegating to [build].
 * @property geometryKey Optional immutable key identifying shared immutable [geometry]. When
 * non-null, a `ContentFeatureHost` may upload [geometry] once per equal key and share the
 * resulting [ContentGeometry] across attached features using reference counting until the last
 * feature sharing that key detaches.
 * @property textureKeys Optional immutable keys identifying shared immutable [textures] by binding
 * index. When a binding is present here, a `ContentFeatureHost` may upload that texture once per
 * equal key (and active mip-skip level) and share the GPU texture across attached features using
 * reference counting until the last feature sharing that key detaches.
 * @param geometryProvider Optional lazy factory that builds [geometry] on demand when [geometryKey] misses the shared geometry cache.
 * @property build Turns the registry's output into the feature that records with it.
 *
 * Mutable textures opt into [textureUpdates]. Backends prepare regions before any depth or scene
 * pass, retain staging through submission completion, and isolate resources belonging to frames
 * still in flight. Texture shape, descriptor layout and the feature's geometry remain fixed.
 */
@Suppress("LongParameterList") // Additive constructor parameters preserve binary compatibility.
class ContentFeature(
    val name: String,
    val spec: PipelineSpec,
    val textures: Map<Int, TextureAsset> = emptyMap(),
    geometry: MeshGeometry? = null,
    val paint: ContentPaint = ContentPaint.BeforeGeometry,
    val samplesSceneDepth: Boolean = false,
    val depth: PipelineSpec? = null,
    val textureUpdates: ContentTextureUpdates? = null,
    /** Sampler binding to texture binding, when different samplers are required. */
    val samplerTextures: Map<Int, Int> = emptyMap(),
    val samplesMask: Boolean = false,
    val images: Map<Int, GpuImageSource>,
    /**
     * Optional second pipeline spec sharing [spec]'s group-0 uniform and texture layout (for
     * example, a discard-free terrain core-ring pipeline or a Fast-tier procedural shader). Built
     * and owned alongside [spec]; passed to [buildWithAlternate] when non-null.
     */
    val alternateSpec: PipelineSpec?,
    /**
     * Builder receiving both [spec]'s compiled pipeline and [alternateSpec]'s compiled pipeline
     * (when present). Defaults to delegating to [build] when null.
     */
    val buildWithAlternate: ((PipelineHandle, PipelineHandle?, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>)?,
    /**
     * Optional immutable key for deduplicating immutable [geometry] uploads across attached
     * features. Must only be supplied when [hasGeometry] is true.
     */
    val geometryKey: Any?,
    /**
     * Optional immutable keys per binding index for deduplicating immutable [textures] uploads
     * across attached features (for example, terrain layer texture arrays shared across chunks).
     */
    val textureKeys: Map<Int, Any>,
    /**
     * Optional lazy factory that builds [geometry] on demand when [geometryKey] misses the shared
     * GPU geometry cache, avoiding redundant CPU mesh generation on cache hits.
     */
    private val geometryProvider: (() -> MeshGeometry)?,
    val build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
) {
    private var resolvedGeometry: MeshGeometry? = geometry

    /** Whether this feature declares geometry (either eagerly or through a lazy factory). */
    val hasGeometry: Boolean get() = resolvedGeometry != null || geometryProvider != null

    /**
     * Mesh uploaded once with the feature, or null when the feature supplies its own. When built
     * lazily via [geometryProvider], the mesh is generated at most once on first access.
     */
    val geometry: MeshGeometry?
        get() {
            val cached = resolvedGeometry
            if (cached != null) return cached
            val built = geometryProvider?.invoke() ?: return null
            require(spec.vertexFormat == built.format) {
                "Content feature '$name' draws ${built.format} geometry through a " +
                    "${spec.vertexFormat} pipeline. A mismatch here reads a vertex buffer with the " +
                    "wrong stride, which renders scrambled rather than failing."
            }
            resolvedGeometry = built
            return built
        }

    /** A feature whose geometry is supplied eagerly rather than lazily, kept for binary compatibility. */
    @Suppress("LongParameterList")
    constructor(
        name: String,
        spec: PipelineSpec,
        textures: Map<Int, TextureAsset> = emptyMap(),
        geometry: MeshGeometry? = null,
        paint: ContentPaint = ContentPaint.BeforeGeometry,
        samplesSceneDepth: Boolean = false,
        depth: PipelineSpec? = null,
        textureUpdates: ContentTextureUpdates? = null,
        samplerTextures: Map<Int, Int> = emptyMap(),
        samplesMask: Boolean = false,
        images: Map<Int, GpuImageSource>,
        alternateSpec: PipelineSpec?,
        buildWithAlternate: ((PipelineHandle, PipelineHandle?, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>)?,
        geometryKey: Any?,
        textureKeys: Map<Int, Any>,
        build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
    ) : this(
        name,
        spec,
        textures,
        geometry,
        paint,
        samplesSceneDepth,
        depth,
        textureUpdates,
        samplerTextures,
        samplesMask,
        images,
        alternateSpec,
        buildWithAlternate,
        geometryKey,
        textureKeys,
        null,
        build,
    )

    /** A feature whose textures are not shared across attachments, kept for binary compatibility. */
    @Suppress("LongParameterList")
    constructor(
        name: String,
        spec: PipelineSpec,
        textures: Map<Int, TextureAsset> = emptyMap(),
        geometry: MeshGeometry? = null,
        paint: ContentPaint = ContentPaint.BeforeGeometry,
        samplesSceneDepth: Boolean = false,
        depth: PipelineSpec? = null,
        textureUpdates: ContentTextureUpdates? = null,
        samplerTextures: Map<Int, Int> = emptyMap(),
        samplesMask: Boolean = false,
        images: Map<Int, GpuImageSource>,
        alternateSpec: PipelineSpec?,
        buildWithAlternate: ((PipelineHandle, PipelineHandle?, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>)?,
        geometryKey: Any?,
        build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
    ) : this(
        name,
        spec,
        textures,
        geometry,
        paint,
        samplesSceneDepth,
        depth,
        textureUpdates,
        samplerTextures,
        samplesMask,
        images,
        alternateSpec,
        buildWithAlternate,
        geometryKey,
        emptyMap(),
        build,
    )

    /** A feature whose geometry is not shared across attachments, kept for binary compatibility. */
    @Suppress("LongParameterList")
    constructor(
        name: String,
        spec: PipelineSpec,
        textures: Map<Int, TextureAsset> = emptyMap(),
        geometry: MeshGeometry? = null,
        paint: ContentPaint = ContentPaint.BeforeGeometry,
        samplesSceneDepth: Boolean = false,
        depth: PipelineSpec? = null,
        textureUpdates: ContentTextureUpdates? = null,
        samplerTextures: Map<Int, Int> = emptyMap(),
        samplesMask: Boolean = false,
        images: Map<Int, GpuImageSource>,
        alternateSpec: PipelineSpec?,
        buildWithAlternate: ((PipelineHandle, PipelineHandle?, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>)?,
        build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
    ) : this(
        name,
        spec,
        textures,
        geometry,
        paint,
        samplesSceneDepth,
        depth,
        textureUpdates,
        samplerTextures,
        samplesMask,
        images,
        alternateSpec,
        buildWithAlternate,
        null,
        emptyMap(),
        build,
    )

    /** A feature whose textures are all [TextureAsset]s, as before [images]. */
    @Suppress("LongParameterList")
    constructor(
        name: String,
        spec: PipelineSpec,
        textures: Map<Int, TextureAsset> = emptyMap(),
        geometry: MeshGeometry? = null,
        paint: ContentPaint = ContentPaint.BeforeGeometry,
        samplesSceneDepth: Boolean = false,
        depth: PipelineSpec? = null,
        textureUpdates: ContentTextureUpdates? = null,
        samplerTextures: Map<Int, Int> = emptyMap(),
        samplesMask: Boolean = false,
        build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
    ) : this(
        name,
        spec,
        textures,
        geometry,
        paint,
        samplesSceneDepth,
        depth,
        textureUpdates,
        samplerTextures,
        samplesMask,
        emptyMap(),
        null,
        null,
        null,
        emptyMap(),
        build,
    )

    /** A feature without an [alternateSpec], preserving trailing-lambda construction with [images]. */
    @Suppress("LongParameterList")
    constructor(
        name: String,
        spec: PipelineSpec,
        textures: Map<Int, TextureAsset> = emptyMap(),
        geometry: MeshGeometry? = null,
        paint: ContentPaint = ContentPaint.BeforeGeometry,
        samplesSceneDepth: Boolean = false,
        depth: PipelineSpec? = null,
        textureUpdates: ContentTextureUpdates? = null,
        samplerTextures: Map<Int, Int> = emptyMap(),
        samplesMask: Boolean = false,
        images: Map<Int, GpuImageSource>,
        build: (PipelineHandle, UniformBlock, ContentGeometry?) -> RenderFeature<RenderFrameContext>,
    ) : this(
        name,
        spec,
        textures,
        geometry,
        paint,
        samplesSceneDepth,
        depth,
        textureUpdates,
        samplerTextures,
        samplesMask,
        images,
        null,
        null,
        null,
        emptyMap(),
        build,
    )

    /** Builds this feature using [buildWithAlternate] when provided, otherwise [build]. */
    fun buildFeature(
        pipeline: PipelineHandle,
        alternatePipeline: PipelineHandle?,
        uniforms: UniformBlock,
        geometry: ContentGeometry?,
    ): RenderFeature<RenderFrameContext> =
        buildWithAlternate?.invoke(pipeline, alternatePipeline, uniforms, geometry)
            ?: build(pipeline, uniforms, geometry)

    init {
        require(spec.uniforms != null) {
            "Content feature '$name' declares no uniforms. A content feature owns its uniform " +
                "block -- there is no per-draw material to read one from -- so a null layout " +
                "would leave build() with nothing to hand its feature."
        }
        val sampled = spec.materialBindings
            ?.entries
            .orEmpty()
            .filter { it.kind == ResourceKind.SampledTexture }
        val declared = sampled.map { it.binding }.toSet()
        require(textures.keys.none { it in images }) {
            "Content feature '$name' supplies both a texture and an image at ${textures.keys.filter { it in images }.sorted()}."
        }
        require(textureUpdates?.bindings.orEmpty().all { it in declared && it in textures && textures.getValue(it).filtering != com.awakekt.awake.render.texture.TextureFiltering.Linear }) {
            "Mutable content textures must be declared base-level textures."
        }
        require(
            samplerTextures.all { (binding, texture) ->
                spec.materialBindings?.entries?.any { it.binding == binding && it.kind == ResourceKind.Sampler } == true && texture in declared
            },
        ) { "Sampler sources must name declared sampler and texture bindings." }
        // Both directions, because both fail late and neither fails clearly. A supplied texture
        // with no declared binding is written nowhere; a declared binding with no texture leaves
        // a descriptor the shader samples unwritten -- undefined reads on Vulkan, and a
        // bind-group rejection on WebGPU.
        require(textures.keys + images.keys == declared) {
            "Content feature '$name' supplies textures for ${(textures.keys + images.keys).sorted()} but its " +
                "pipeline declares sampled textures at ${declared.sorted()}. Every declared " +
                "binding needs pixel data and every supplied texture needs a binding."
        }
        // The texture's shape -- 2D, array or cube -- is the one property the shader also states,
        // so it is the one that can disagree. Sampling a 2D view through a `texture_2d_array`
        // declaration is a Vulkan validation error naming a descriptor index, far from the asset.
        sampled.forEach { entry ->
            if (entry.binding in images) {
                require(!entry.cubemap && !entry.arrayed) {
                    "Content feature '$name' supplies an image at binding ${entry.binding}, which its pipeline declares as " +
                        "${if (entry.cubemap) "texture_cube" else "texture_2d_array"}; an image is a single 2D texture."
                }
                return@forEach
            }
            val texture = textures.getValue(entry.binding)
            val (declaredAs, matches) = when {
                entry.cubemap -> "texture_cube" to texture.isCubemap
                entry.arrayed -> "texture_2d_array" to (texture.layerCount > 1 && !texture.isCubemap)
                else -> "texture_2d" to (texture.layerCount == 1)
            }
            require(matches) {
                val supplied = if (texture.isCubemap) "a cubemap" else "${texture.layerCount} layer(s)"
                "Content feature '$name' declares binding ${entry.binding} as $declaredAs but supplies $supplied there."
            }
        }
        require(depth == null || (depth.vertexFormat == spec.vertexFormat && depth.uniforms === spec.uniforms)) {
            "Content feature '$name' casts through a depth pipeline whose vertex format or uniform " +
                "layout differs from its own. The depth pass draws the same geometry with the same " +
                "uniform block, so the two have to read them alike."
        }
        require(geometryKey == null || hasGeometry) {
            "Content feature '$name' declares geometryKey '$geometryKey' without geometry."
        }
        require(resolvedGeometry == null || geometryProvider == null) {
            "Content feature '$name' supplies both eager geometry and a lazy geometryProvider."
        }
        require(textureKeys.keys.all { it in textures && it !in textureUpdates?.bindings.orEmpty() }) {
            "Content feature '$name' declares textureKeys for bindings ${textureKeys.keys.sorted()} " +
                "which must be immutable TextureAsset bindings."
        }
        require(resolvedGeometry == null || spec.vertexFormat == resolvedGeometry?.format) {
            "Content feature '$name' draws ${resolvedGeometry?.format} geometry through a " +
                "${spec.vertexFormat} pipeline. A mismatch here reads a vertex buffer with the " +
                "wrong stride, which renders scrambled rather than failing."
        }
    }
}

/**
 * Where a [ContentFeature] sits in the scene pass's paint order.
 *
 * Backdrops, opaque scene content and covering effects are recorded in that order. A feature
 * that attaches later still records in its own phase.
 */
enum class ContentPaint {
    /** Before the opaque geometry, which then paints over it -- a sky. */
    BeforeGeometry,

    /** After it, covering what it drew -- fog, and anything else reading the scene depth. */
    AfterGeometry,

    /** After backdrops and before the scene's opaque and blended draws, for surfaces such as terrain. */
    OpaqueGeometry,

    /**
     * After opaque scene meshes and [OpaqueGeometry] (depth written) and before transparent draws:
     * far-plane skyboxes and celestial bodies depth-tested with `LESS_EQUAL` so hardware Early-Z
     * rejects every sky pixel covered by terrain or opaque geometry.
     */
    AfterOpaque,

    /**
     * After opaque geometry (and scene depth) and before transparent scene draws such as particles
     * and effects -- for world-space water and cloud sheets that splashes and ripples blend over.
     */
    BeforeTransparent,
}

/**
 * A content feature's own uploaded geometry: the subset of `PreparedDraw` a feature that records
 * its own draw actually needs.
 *
 * Backend-neutral because [BufferHandle] is a marker interface each backend's own handle type
 * implements -- so this carries real GPU buffers without the render contract's `Mesh` having to
 * expose them, which it deliberately does not.
 *
 * @property vertexBuffer The uploaded vertices.
 * @property indexBuffer The uploaded indices, or null for a non-indexed draw.
 * @property elementCount Index count when [indexBuffer] is set, vertex count otherwise -- the
 * same convention `PreparedDraw.elementCount` uses.
 */
class ContentGeometry(
    val vertexBuffer: BufferHandle,
    val indexBuffer: BufferHandle?,
    val elementCount: Int,
)

/**
 * What a [ContentFeature] with a [ContentFeature.depth] pipeline hands the engine's depth pass:
 * its draw for one frame, recorded in every depth sub-pass that frame renders.
 *
 * The depth pass is recorded before the scene pass, so the draw's uniform block holds whatever
 * the feature writes when it records the scene pass; both backends submit the frame only after
 * that, so the depth pass reads this frame's values.
 */
fun interface ContentDepthSource {
    /**
     * The draw in [frameIndex]'s uniform slot, or null when the feature draws nothing this frame.
     * Read once per depth sub-pass and not kept past it, so a feature may reuse one object.
     */
    fun depthDraw(frameIndex: Int, environment: GpuEnvironmentState): PreparedDraw?

    /**
     * Writes culled contiguous index-buffer runs (`[outFirstIndices[i], outIndexCounts[i])`) for
     * one depth sub-pass and returns the run count (`0` skips drawing in this sub-pass). Returns
     * `-1` (the default) when this source does not partition its depth mesh and the caller should
     * issue a single full draw from [depthDraw].
     *
     * @param frameIndex Frame-in-flight slot index matching [depthDraw].
     * @param environment Frame environment state controlling feature visibility.
     * @param viewProjection View-projection matrix for this depth sub-pass, or null when unavailable.
     * @param cameraEye World-space camera eye used to anchor view-centered meshes, or null.
     * @param castingOnly True for shadow cascades (5 casting planes omitting near so casters toward
     * the light are kept); false for camera-space depth passes (all 6 frustum planes).
     * @param outFirstIndices Caller-owned scratch buffer receiving each run's starting index.
     * @param outIndexCounts Caller-owned scratch buffer receiving each run's index count.
     */
    @Suppress("LongParameterList")
    fun depthDrawRanges(
        frameIndex: Int,
        environment: GpuEnvironmentState,
        viewProjection: Mat4?,
        cameraEye: Vec3f?,
        castingOnly: Boolean,
        outFirstIndices: IntArray,
        outIndexCounts: IntArray,
    ): Int = -1
}
