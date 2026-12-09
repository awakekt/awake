/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.command

import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.render.material.GpuMaterial
import com.awakekt.awake.render.mesh.GpuMesh
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode

/**
 * Backend-neutral request for one GPU draw.
 *
 * This is a preparation input, not an RHI submission packet: it contains opaque resource handles
 * and generic draw state, while [GpuResolvedDraw] is the only type accepted by the renderer's
 * submission path. Scene modules may alias this as their authored draw command, but the request
 * itself contains no ECS, camera, material-authoring, or backend type.
 *
 * **Lifetime.** A producer may pool and rewrite requests (see [set]): a request, and the [model]
 * and [worldBounds] it references, are valid only until the producer's next collection. Read
 * what you need within the pass that received the request, and copy anything that must outlive
 * it. Because the properties are mutable, [equals] and [hashCode] can change after construction,
 * so do not use a request as a map key or set element.
 */
data class GpuDrawRequest(
    /** The GPU mesh geometry to draw. */
    var mesh: GpuMesh,
    /** The GPU material to bind for shading. */
    var material: GpuMaterial,
    /** The world transform model matrix for this draw. */
    var model: Mat4 = Mat4(),
    /** Format-specific extra lanes; the selected pipeline's declared layout owns them. */
    var extraUniformFloats: FloatArray = EMPTY_UNIFORM_FLOATS,
    /**
     * Parameter vector passed to vertex animation shaders (e.g. wind/sway offset). The default is
     * one shared zero vector: assign a new vector to change it, never write into it.
     */
    var vertexAnimation: Vec3f = NO_VERTEX_ANIMATION,
    /** Current elapsed simulation time in seconds for shader animations. */
    var timeSeconds: Float = 0f,
    /** List of per-instance model transform matrices for instanced rendering, or `null`. */
    var instanceModels: List<Mat4>? = null,
    /** List of per-instance skeletal joint matrix palettes, or `null`. */
    var instanceJointPalettes: List<FloatArray>? = null,
    /** List of per-instance tint colors, or `null`. */
    var instanceColors: List<Vec4>? = null,
    /** List of per-instance animation playback frames, or `null`. */
    var instanceFrames: List<Float>? = null,
    /** Face culling mode to apply when rasterizing this draw. */
    var cullMode: CullMode = CullMode.None,
    /** Alpha blending and transparency discard mode. */
    var alphaMode: AlphaMode = AlphaMode.Opaque,
    /** Alpha threshold for mask discard testing when [alphaMode] is [AlphaMode.Mask]. */
    var alphaCutoff: Float = DEFAULT_ALPHA_CUTOFF,
    /** Whether this draw uses alpha blending and should be ordered during the transparent pass. */
    var transparent: Boolean = false,
    /** Drawn into shadow maps only, never into the scene: a stand-in caster for something the
     * scene draws another way. */
    var shadowsOnly: Boolean = false,
    /** World-space bounds, when known, so a shadow pass can skip a caster it cannot see. Null
     * casts into every shadow pass. */
    var worldBounds: Aabb? = null,
    /** With [transparent], adds its colour to what is behind it rather than covering it: glows,
     * fire, light shafts. */
    var additive: Boolean = false,
    /** Transparent draws with higher orders blend after lower orders within a [sortLayer]; ties use camera depth. */
    var sortOrder: Int = 0,
    /**
     * The layer of the frame's mask pass this draw is also drawn into, depth only and from the
     * camera, or [NO_MASK_LAYER]. What a mask is for, such as an outline drawn around it, is the
     * business of whatever samples it.
     */
    var maskLayer: Int = NO_MASK_LAYER,
    /**
     * The transparent paint layer, ordered before [sortOrder]: a transparent draw on a higher layer
     * blends after every one on a lower layer, whatever their orders. 0, the default, is the layer
     * every draw is on until something places it, such as a sprite's named sorting layer.
     */
    var sortLayer: Int = 0,
    /**
     * Drawn into the shadow maps as well as the scene. False keeps the draw out of every shadow
     * pass while the scene still draws it: a decal, a ground card, distant filler. A [shadowsOnly]
     * draw that does not cast draws nowhere. Only an opaque draw casts either way.
     */
    var castsShadows: Boolean = true,
    /**
     * The frame's covering content features (`ContentPaint.AfterGeometry` passes that shade by
     * scene depth, such as distance fog) leave the pixels this draw wins as it drew them: a draw
     * whose colour must reach the target as it left the shader. An opaque draw is also drawn into
     * the mask's [COVERING_EXEMPT_MASK_LAYER], which those coverings read; a [transparent] one is
     * not marked.
     */
    var exemptFromCoverings: Boolean = false,
) {
    /**
     * How much of an opaque draw shows, from `0` to `1`: below `1` its shader discards the rest of
     * its pixels in a fixed screen-space dither, so it reads as see-through while it stays in the
     * opaque pass, needs no depth sorting and casts its shadow as before. `1`, the default, draws it
     * exactly as without it. [set] puts it back to `1`; a producer sets it after.
     */
    var fadeOpacity: Float = 1f

    /** With [transparent], requests a blended pipeline that also writes depth. [set] clears it. */
    var depthWrite: Boolean = false

    /**
     * Per-draw multiplier for scene dynamic surface coating (`0` exempts this draw such as faces or
     * sheltered interiors, `1` uses the scene's coating amount unchanged, up to `2` amplifies it).
     * [set] resets it to `1`.
     */
    var surfaceDepositScale: Float = 1f

    /**
     * Per-draw spatial randomization seed shifting procedural deposit noise so distinct entities
     * wearing identical gear receive unique organic clump patterns. [set] resets it to `0`.
     */
    var surfaceDepositSeed: Float = 0f

    /**
     * Optional pose-revision and compact-palette metadata for single or instanced skinned draws,
     * kept behind one nullable reference so non-skinned requests stay compact. [set] clears it.
     */
    var skinnedPaletteMetadata: SkinnedPaletteMetadata? = null

    /**
     * Mutates this request in place so a pool can reuse the instance without allocating.
     * [model] and [vertexAnimation] have no default: `Mat4()` and `Vec3f.ZERO` each build a new
     * object on every read, so a default would allocate per call. The constructor's default
     * vector is a shared one for that reason.
     */
    @Suppress("LongParameterList")
    fun set(
        mesh: GpuMesh,
        material: GpuMaterial,
        model: Mat4,
        extraUniformFloats: FloatArray = EMPTY_UNIFORM_FLOATS,
        vertexAnimation: Vec3f,
        timeSeconds: Float = 0f,
        instanceModels: List<Mat4>? = null,
        instanceJointPalettes: List<FloatArray>? = null,
        instanceColors: List<Vec4>? = null,
        instanceFrames: List<Float>? = null,
        cullMode: CullMode = CullMode.None,
        alphaMode: AlphaMode = AlphaMode.Opaque,
        alphaCutoff: Float = DEFAULT_ALPHA_CUTOFF,
        transparent: Boolean = false,
        shadowsOnly: Boolean = false,
        worldBounds: Aabb? = null,
        additive: Boolean = false,
        sortOrder: Int = 0,
        maskLayer: Int = NO_MASK_LAYER,
        sortLayer: Int = 0,
        castsShadows: Boolean = true,
        exemptFromCoverings: Boolean = false,
    ): GpuDrawRequest {
        this.mesh = mesh
        this.material = material
        this.model = model
        this.extraUniformFloats = extraUniformFloats
        this.vertexAnimation = vertexAnimation
        this.timeSeconds = timeSeconds
        this.instanceModels = instanceModels
        this.instanceJointPalettes = instanceJointPalettes
        this.instanceColors = instanceColors
        this.instanceFrames = instanceFrames
        this.cullMode = cullMode
        this.alphaMode = alphaMode
        this.alphaCutoff = alphaCutoff
        this.transparent = transparent
        this.shadowsOnly = shadowsOnly
        this.worldBounds = worldBounds
        this.additive = additive
        this.sortOrder = sortOrder
        this.maskLayer = maskLayer
        this.sortLayer = sortLayer
        this.castsShadows = castsShadows
        this.exemptFromCoverings = exemptFromCoverings
        this.fadeOpacity = 1f
        this.depthWrite = false
        this.surfaceDepositScale = 1f
        this.surfaceDepositSeed = 0f
        this.skinnedPaletteMetadata = null
        return this
    }

    /** [GpuDrawRequest] as it was before `exemptFromCoverings`: hidden, and kept so a consumer compiled against it still links. */
    @Suppress("LongParameterList")
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        mesh: GpuMesh,
        material: GpuMaterial,
        model: Mat4 = Mat4(),
        extraUniformFloats: FloatArray = EMPTY_UNIFORM_FLOATS,
        vertexAnimation: Vec3f = NO_VERTEX_ANIMATION,
        timeSeconds: Float = 0f,
        instanceModels: List<Mat4>? = null,
        instanceJointPalettes: List<FloatArray>? = null,
        instanceColors: List<Vec4>? = null,
        instanceFrames: List<Float>? = null,
        cullMode: CullMode = CullMode.None,
        alphaMode: AlphaMode = AlphaMode.Opaque,
        alphaCutoff: Float = DEFAULT_ALPHA_CUTOFF,
        transparent: Boolean = false,
        shadowsOnly: Boolean = false,
        worldBounds: Aabb? = null,
        additive: Boolean = false,
        sortOrder: Int = 0,
        maskLayer: Int = NO_MASK_LAYER,
        sortLayer: Int = 0,
        castsShadows: Boolean = true,
    ) : this(
        mesh, material, model, extraUniformFloats, vertexAnimation, timeSeconds, instanceModels, instanceJointPalettes,
        instanceColors, instanceFrames, cullMode, alphaMode, alphaCutoff, transparent, shadowsOnly, worldBounds, additive,
        sortOrder, maskLayer, sortLayer, castsShadows, exemptFromCoverings = false,
    )

    /** [copy] as it was before `exemptFromCoverings`: hidden, and kept so a consumer compiled against it still links. */
    @Suppress("LongParameterList")
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        mesh: GpuMesh = this.mesh,
        material: GpuMaterial = this.material,
        model: Mat4 = this.model,
        extraUniformFloats: FloatArray = this.extraUniformFloats,
        vertexAnimation: Vec3f = this.vertexAnimation,
        timeSeconds: Float = this.timeSeconds,
        instanceModels: List<Mat4>? = this.instanceModels,
        instanceJointPalettes: List<FloatArray>? = this.instanceJointPalettes,
        instanceColors: List<Vec4>? = this.instanceColors,
        instanceFrames: List<Float>? = this.instanceFrames,
        cullMode: CullMode = this.cullMode,
        alphaMode: AlphaMode = this.alphaMode,
        alphaCutoff: Float = this.alphaCutoff,
        transparent: Boolean = this.transparent,
        shadowsOnly: Boolean = this.shadowsOnly,
        worldBounds: Aabb? = this.worldBounds,
        additive: Boolean = this.additive,
        sortOrder: Int = this.sortOrder,
        maskLayer: Int = this.maskLayer,
        sortLayer: Int = this.sortLayer,
        castsShadows: Boolean = this.castsShadows,
    ): GpuDrawRequest = copy(
        mesh, material, model, extraUniformFloats, vertexAnimation, timeSeconds, instanceModels, instanceJointPalettes,
        instanceColors, instanceFrames, cullMode, alphaMode, alphaCutoff, transparent, shadowsOnly, worldBounds, additive,
        sortOrder, maskLayer, sortLayer, castsShadows, exemptFromCoverings = exemptFromCoverings,
    )

    /** [set] as it was before `exemptFromCoverings`, which it clears: hidden, and kept so a consumer compiled against it still links. */
    @Suppress("LongParameterList")
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun set(
        mesh: GpuMesh,
        material: GpuMaterial,
        model: Mat4,
        extraUniformFloats: FloatArray = EMPTY_UNIFORM_FLOATS,
        vertexAnimation: Vec3f,
        timeSeconds: Float = 0f,
        instanceModels: List<Mat4>? = null,
        instanceJointPalettes: List<FloatArray>? = null,
        instanceColors: List<Vec4>? = null,
        instanceFrames: List<Float>? = null,
        cullMode: CullMode = CullMode.None,
        alphaMode: AlphaMode = AlphaMode.Opaque,
        alphaCutoff: Float = DEFAULT_ALPHA_CUTOFF,
        transparent: Boolean = false,
        shadowsOnly: Boolean = false,
        worldBounds: Aabb? = null,
        additive: Boolean = false,
        sortOrder: Int = 0,
        maskLayer: Int = NO_MASK_LAYER,
        sortLayer: Int = 0,
        castsShadows: Boolean = true,
    ): GpuDrawRequest = set(
        mesh, material, model, extraUniformFloats, vertexAnimation, timeSeconds, instanceModels, instanceJointPalettes,
        instanceColors, instanceFrames, cullMode, alphaMode, alphaCutoff, transparent, shadowsOnly, worldBounds, additive,
        sortOrder, maskLayer, sortLayer, castsShadows, exemptFromCoverings = false,
    )
}

/** A [GpuDrawRequest.maskLayer] that draws into no mask. */
const val NO_MASK_LAYER = -1

/** Sentinel [SkinnedPaletteMetadata.paletteRevision] meaning pose dirtiness is untracked. */
const val NO_PALETTE_REVISION = -1L

/**
 * Optional pose-revision and compact-palette metadata attached to a skinned [GpuDrawRequest]
 * (either a single posed draw or a chunked skinned-instanced draw). Stored behind one nullable
 * reference on [GpuDrawRequest] so static and UI draw requests stay compact.
 */
class SkinnedPaletteMetadata(
    /** Monotonic revision for a single posed skinned draw, or [NO_PALETTE_REVISION]. */
    var paletteRevision: Long = NO_PALETTE_REVISION,
    /** Compact unpadded joint palette when `extraUniformFloats` holds a padded `SkinnedMaterialLayout`. */
    var sourceJointPalette: FloatArray? = null,
    /** Per-instance revisions aligned with `instanceJointPalettes` starting at [instanceRevisionOffset]. */
    var instanceRevisions: LongArray? = null,
    /** Starting index into [instanceRevisions] for chunked skinned-instanced draws. */
    var instanceRevisionOffset: Int = 0,
)

/** How many layers the engine's mask target has: [GpuDrawRequest.maskLayer] is below this. */
const val MASK_LAYER_COUNT = 2

/**
 * The mask layer holding the camera depth of [GpuDrawRequest.exemptFromCoverings] draws, after the
 * [MASK_LAYER_COUNT] layers a draw's [GpuDrawRequest.maskLayer] can name. A covering skips a pixel
 * whose nearest surface this layer holds.
 */
const val COVERING_EXEMPT_MASK_LAYER = MASK_LAYER_COUNT

/** Layers the mask target is built with: every [GpuDrawRequest.maskLayer] and [COVERING_EXEMPT_MASK_LAYER]. */
const val MASK_TARGET_LAYER_COUNT = MASK_LAYER_COUNT + 1

private val EMPTY_UNIFORM_FLOATS = FloatArray(0)

/**
 * The default [GpuDrawRequest.vertexAnimation]. `Vec3f.ZERO` builds a new vector on every read
 * (a `Vec3f` is mutable, so the constant cannot be shared), which made every request built
 * without an animation allocate one. Requests share this instead: nothing writes into a
 * request's vector, it is replaced. `SceneDrawCollector` shares one the same way.
 */
private val NO_VERTEX_ANIMATION = Vec3f(0f, 0f, 0f)
private const val DEFAULT_ALPHA_CUTOFF = 0.5f
