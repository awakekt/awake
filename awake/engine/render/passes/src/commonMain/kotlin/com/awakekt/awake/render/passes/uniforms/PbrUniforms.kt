/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes.uniforms

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.putFloats
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.uniforms.ShadowCascadeUniforms
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.renderer.SkinnedMaterialLayout
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.render.renderer.UniformWriter

/** No metal, half-rough -- a plain lit surface when a `RenderDrawCommand` supplies no PBR factors. */
const val DEFAULT_METALLIC = 0f

/** Default roughness value when none is supplied. */
const val DEFAULT_ROUGHNESS = 0.5f

/**
 * A textured draw's factors when it carries none: a plain half-rough dielectric. An imported material
 * brings its own factors (glTF's own defaults are 1 and 1, applied by its importer, not here).
 */
const val DEFAULT_METALLIC_FACTOR = 0f

/** Default roughness factor for textured materials when none is supplied. */
const val DEFAULT_ROUGHNESS_FACTOR = 0.5f

/** glTF's `baseColorFactor` default -- opaque white, i.e. the texture passes through untinted. */
val DEFAULT_BASE_COLOR_FACTOR: Color = Color.White

/** glTF's `emissiveFactor` default -- no self-illumination. Alpha is an unread pad slot. */
val DEFAULT_EMISSIVE_FACTOR: Color = Color(r = 0f, g = 0f, b = 0f, a = 0f)

/**
 * Packs `[metallic, roughness, pad, pad]` for the untextured lit path.
 *
 * @param drawCall Supplies the factors through `extraUniformFloats`, or nothing for the defaults.
 * @return Exactly [PBR_MATERIAL_FLOATS] floats.
 */
fun pbrMaterialFloats(drawCall: RenderDrawCommand): FloatArray = pbrMaterialPayload(drawCall.extraUniformFloats)

/**
 * How a textured material's texture moves: a frame sheet played in reading order (left to right,
 * then top to bottom of the image), and a UV scroll. [None] is a still texture.
 *
 * @property columns Frame-sheet columns.
 * @property rows Frame-sheet rows.
 * @property frameCount Frames played, from [firstFrame]; at most [columns] x [rows]. A run that
 * starts after the first cell must say how long it is: the default is the whole sheet.
 * @property framesPerSecond Playback rate; 0 holds the run's first frame.
 * @property scrollU UV units per second along U.
 * @property scrollV UV units per second along V, toward the bottom of the image.
 * @property firstFrame The cell the run starts at, counted in reading order from 0 at the top left.
 * One sheet can hold several runs (an idle, a walk) and each draw plays its own. With
 * [framesPerSecond] 0 this is how a draw shows one chosen cell.
 */
data class TextureAnimation(
    val columns: Int = 1,
    val rows: Int = 1,
    val frameCount: Int = columns * rows,
    val framesPerSecond: Float = 0f,
    val scrollU: Float = 0f,
    val scrollV: Float = 0f,
    val firstFrame: Int = 0,
) {
    init {
        require(columns >= 1 && rows >= 1) { "A frame sheet needs at least one column and row: ${columns}x$rows." }
        require(frameCount in 1..columns * rows) { "$frameCount frames do not fit a ${columns}x$rows sheet." }
        require(firstFrame >= 0 && firstFrame + frameCount <= columns * rows) {
            "$frameCount frames from frame $firstFrame do not fit a ${columns}x$rows sheet."
        }
        require(framesPerSecond >= 0f && framesPerSecond.isFinite()) { "framesPerSecond must be finite and >= 0." }
        require(scrollU.isFinite() && scrollV.isFinite()) { "The UV scroll must be finite." }
    }

    /** Companion object providing common texture animation configurations. */
    companion object {
        /** A still texture. */
        val None: TextureAnimation = TextureAnimation()
    }
}

/**
 * A skinned draw's `extraUniformFloats` tinted by its material: [palette], then [baseColorFactor],
 * [emissiveFactor] (with [reflectance] in `.w`), and `[metallic, roughness, 0, unlit]` in `pbrFactors`,
 * laid out as [SkinnedMaterialLayout]. Written into [into], so a caller that draws every frame reuses one array.
 */
@Suppress("LongParameterList")
fun skinnedMaterialFloats(
    palette: FloatArray,
    baseColorFactor: Color,
    emissiveFactor: Color,
    into: FloatArray = FloatArray(SkinnedMaterialLayout.total),
    unlit: Boolean = false,
    metallic: Float = DEFAULT_METALLIC_FACTOR,
    roughness: Float = DEFAULT_ROUGHNESS_FACTOR,
    reflectance: Float = 0f,
): FloatArray {
    val layout = SkinnedMaterialLayout
    val paletteEnd = layout.offsetOf(UniformFields.BaseColorFactor)
    require(into.size == layout.total) { "A skinned material payload holds ${layout.total} floats, not ${into.size}." }
    require(palette.size <= paletteEnd) { "${palette.size} palette floats exceed the $paletteEnd a skinned draw holds." }
    into.putFloats(0, palette)
    into.fill(0f, palette.size, paletteEnd)
    layout.writeVec4(into, UniformFields.BaseColorFactor, baseColorFactor.r, baseColorFactor.g, baseColorFactor.b, baseColorFactor.a)
    layout.writeVec4(into, UniformFields.EmissiveFactor, emissiveFactor.r, emissiveFactor.g, emissiveFactor.b, reflectance)
    layout.writeVec4(into, UniformFields.PbrFactors, metallic, roughness, 0f, if (unlit) SKINNED_UNLIT else 0f)
    return into
}

/** [skinnedMaterialFloats] as it was before metallic/roughness/reflectance: hidden, kept for binary compatibility. */
@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
fun skinnedMaterialFloats(
    palette: FloatArray,
    baseColorFactor: Color,
    emissiveFactor: Color,
    into: FloatArray = FloatArray(SkinnedMaterialLayout.total),
    unlit: Boolean = false,
): FloatArray = skinnedMaterialFloats(palette, baseColorFactor, emissiveFactor, into, unlit, DEFAULT_METALLIC_FACTOR, DEFAULT_ROUGHNESS_FACTOR, 0f)

/** [skinnedMaterialFloats] as it was before `unlit`: hidden, and kept so a consumer compiled against it still links. */
@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
fun skinnedMaterialFloats(
    palette: FloatArray,
    baseColorFactor: Color,
    emissiveFactor: Color,
    into: FloatArray = FloatArray(SkinnedMaterialLayout.total),
): FloatArray = skinnedMaterialFloats(palette, baseColorFactor, emissiveFactor, into, unlit = false)

/**
 * Packs authored PBR factors without making scene extraction know the GPU lane order.
 *
 * [litWhenAdditive] keeps a textured draw lit when it blends additively, where it would otherwise
 * add only its own colour; [unlit] skips lighting and tone mapping so the draw outputs its stored
 * colour (see [TexturedBlend]). Both ride in `pbrFactors.w` for the shared packer, which replaces
 * the lane with the draw's [TexturedBlend] code. [reflectance] rides in `emissiveFactor.w`.
 */
@Suppress("LongParameterList") // One argument per authored material value.
fun pbrMaterialFloats(
    metallic: Float,
    roughness: Float,
    baseColorFactor: Color,
    emissiveFactor: Color,
    textureAnimation: TextureAnimation = TextureAnimation.None,
    litWhenAdditive: Boolean = false,
    unlit: Boolean = false,
    reflectance: Float = 0f,
): FloatArray = UniformWriter(MaterialUniformLayouts.PbrTexturedMaterial)
    .put(UniformFields.PbrFactors, metallic, roughness, 0f, authoredShadingFlags(litWhenAdditive, unlit))
    .put(UniformFields.BaseColorFactor, baseColorFactor)
    .put(UniformFields.EmissiveFactor, emissiveFactor.r, emissiveFactor.g, emissiveFactor.b, reflectance)
    .putTextureAnimation(textureAnimation)
    .build()

/** [pbrMaterialFloats] as it was before `reflectance`: hidden, kept for binary compatibility. */
@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
@Suppress("LongParameterList")
fun pbrMaterialFloats(
    metallic: Float,
    roughness: Float,
    baseColorFactor: Color,
    emissiveFactor: Color,
    textureAnimation: TextureAnimation = TextureAnimation.None,
    litWhenAdditive: Boolean = false,
    unlit: Boolean = false,
): FloatArray =
    pbrMaterialFloats(metallic, roughness, baseColorFactor, emissiveFactor, textureAnimation, litWhenAdditive, unlit, reflectance = 0f)

/** [pbrMaterialFloats] as it was before `unlit`: hidden, and kept so a consumer compiled against it still links. */
@Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
@Suppress("LongParameterList") // One argument per authored material value.
fun pbrMaterialFloats(
    metallic: Float,
    roughness: Float,
    baseColorFactor: Color,
    emissiveFactor: Color,
    textureAnimation: TextureAnimation = TextureAnimation.None,
    litWhenAdditive: Boolean = false,
): FloatArray =
    pbrMaterialFloats(metallic, roughness, baseColorFactor, emissiveFactor, textureAnimation, litWhenAdditive, unlit = false)

private fun UniformWriter.putTextureAnimation(animation: TextureAnimation): UniformWriter = this
    .put(
        UniformFields.TextureFrames,
        animation.columns.toFloat(),
        animation.rows.toFloat(),
        animation.framesPerSecond,
        animation.frameCount.toFloat(),
    )
    .put(UniformFields.TextureScroll, animation.scrollU, animation.scrollV, 0f, animation.firstFrame.toFloat())

/**
 * Same typed defaulting for backend source adapters that carry only the raw extra payload, written
 * into [into] when given (an array of the layout's size, refilled per draw) instead of a new array.
 */
internal fun pbrMaterialFloats(values: FloatArray, into: FloatArray? = null): FloatArray = pbrMaterialPayload(values, into)

/**
 * How a textured draw meets what is behind it: the code the shared packer writes in the textured
 * block's `pbrFactors.w`, decided once from the draw's blend and its material, so both backends'
 * textured shaders read the same answer.
 *
 * Every mode is lit or unlit the same way on both backends; only an additive draw's lighting is a
 * choice, its material's (`litWhenAdditive` in [pbrMaterialFloats]).
 *
 * @property code The value the textured shader branches on. Stable: it is shader ABI.
 */
enum class TexturedBlend(val code: Int) {
    /** Covers what is behind it, opaque or alpha-blended: lit, and fogged toward the fog colour. */
    Covers(0),

    /**
     * Adds its own colour to what is behind it, unlit: its base and emissive colour only, so a
     * black texel adds nothing. Fog fades it out, because the fog is already behind it. What an
     * additive draw does by default: glows, fire, sparks, light shafts.
     */
    AddsUnlit(1),

    /**
     * Adds its lit colour: shaded by the sun, its shadows, the ambient and the point lights exactly
     * as a covering surface is, then added. Fog fades it out as it does [AddsUnlit]. An additive
     * draw whose material asks to stay lit.
     */
    AddsLit(2),

    /**
     * Draws `baseColorFactor * texture * vertexColor` as stored, skipping lighting, tone mapping
     * and fog: a material with `unlit = true`.
     */
    Unlit(3),
}

/**
 * Packs `[metallic, roughness, alphaCutoff, blend] + baseColorFactor.rgba + emissiveFactor.rgba`
 * and the texture animation for the textured glTF PBR path.
 *
 * @param drawCall Supplies the factors through `extraUniformFloats`, or nothing for the defaults.
 * The third float in the metallic/roughness vec4 is the draw's alpha cutoff, which masked depth
 * shaders read, and the fourth is the draw's [TexturedBlend] code: a draw blended additively adds
 * unlit unless its material asked to stay lit. The draw's time goes in the texture scroll's `z`,
 * which the animation reads, when the animation moves; a still texture gets 0 there.
 *
 * @return Exactly [PBR_TEXTURED_MATERIAL_FLOATS] floats.
 */
fun pbrTexturedMaterialFloats(drawCall: RenderDrawCommand): FloatArray =
    applyTexturedChannelMask(
        texturedMaterialPayload(drawCall.extraUniformFloats, drawCall.coverageCutoff, drawCall.blendsAdditively, drawCall.timeSeconds),
        drawCall.material.pbrChannelMask,
    )

/**
 * The alpha textured shaders discard below: the draw's cutoff when its material is masked, and 0
 * otherwise, so an opaque material's texture alpha, which often means nothing, cuts nothing.
 */
val RenderDrawCommand.coverageCutoff: Float
    get() = if (alphaMode == AlphaMode.Masked) alphaCutoff else 0f

/** Whether the draw adds its colour to what is behind it: [RenderDrawCommand.additive] only counts on a transparent draw. */
internal val RenderDrawCommand.blendsAdditively: Boolean
    get() = transparent && additive

/**
 * The textured material block for [values], stamped with the draw's [alphaCutoff], its
 * [TexturedBlend] (from whether it blends [additive]ly and whether [values] asks to stay lit), and
 * [timeSeconds]. A payload of only the three factor fields (from before texture animation) keeps
 * its factors and plays no animation. Written into [into] when given, an array of the layout's
 * size that the caller refills per draw, rather than a new array.
 */
internal fun texturedMaterialPayload(
    values: FloatArray,
    alphaCutoff: Float,
    additive: Boolean,
    timeSeconds: Float,
    into: FloatArray? = null,
): FloatArray {
    val layout = MaterialUniformLayouts.PbrTexturedMaterial
    val output = into ?: FloatArray(layout.total)
    when {
        values.size >= layout.total -> copyFloatRange(values, output, layout.total)
        values.size >= FACTOR_FLOATS -> {
            copyFloatRange(values, output, FACTOR_FLOATS)
            copyFloatRange(DEFAULT_PBR_TEXTURED_MATERIAL, output, layout.total - FACTOR_FLOATS, FACTOR_FLOATS, FACTOR_FLOATS)
        }
        else -> output.putFloats(0, DEFAULT_PBR_TEXTURED_MATERIAL)
    }
    // Read lanes directly from layout offsets rather than layout.readVec4: three Vec4 allocations per textured
    // draw were ~96 B of per-draw garbage on every frame (#1742).
    val pbrAt = TEXTURED_PBR_FACTORS_AT
    val flags = (output[pbrAt + VEC4_W] + FLAG_ROUNDING).toInt()
    val blend = texturedBlend(
        additive = additive,
        litWhenAdditive = (flags and FLAG_LIT_WHEN_ADDITIVE) != 0,
        unlit = (flags and FLAG_UNLIT) != 0,
    )
    output[pbrAt + VEC4_Z] = alphaCutoff
    output[pbrAt + VEC4_W] = blend.code.toFloat()
    val framesAt = TEXTURED_FRAMES_AT
    val scrollAt = TEXTURED_SCROLL_AT
    val clock = textureAnimationClock(
        output[framesAt],
        output[framesAt + VEC4_Y],
        output[framesAt + VEC4_Z],
        output[scrollAt],
        output[scrollAt + VEC4_Y],
        timeSeconds,
    )
    output[scrollAt + VEC4_Z] = clock
    return output
}

/** Stamps [channelMask] into an already-packed textured material payload's `pbrFactors.w` lane. */
internal fun applyTexturedChannelMask(payload: FloatArray, channelMask: Int): FloatArray {
    if (channelMask != PbrChannelMask.ALL) {
        val lane = TEXTURED_PBR_FACTORS_AT + VEC4_W
        val blendCode = (payload[lane] + FLAG_ROUNDING).toInt()
        payload[lane] = PbrChannelMask.encode(blendCode, channelMask)
    }
    return payload
}

/**
 * Textured PBR payload for a skinned-instanced draw whose `extraUniformFloats` carries either
 * `SkinnedInstanceBatching`'s 4-float `[metallic, roughness, 0, unlit]` shared factors or an empty
 * array (bare joint palettes, defaulting to `roughness = 1.0` matching `skinnedDrawBlockFloats`).
 */
internal fun skinnedInstancedTexturedPayload(
    values: FloatArray,
    alphaCutoff: Float,
    into: FloatArray?,
    channelMask: Int = PbrChannelMask.ALL,
): FloatArray {
    val layout = MaterialUniformLayouts.PbrTexturedMaterial
    val output = into ?: FloatArray(layout.total)
    copyFloatRange(DEFAULT_PBR_TEXTURED_MATERIAL, output, layout.total, 0, 0)
    val pbrAt = TEXTURED_PBR_FACTORS_AT
    val unlit: Boolean
    if (values.size >= PBR_MATERIAL_FLOATS) {
        output[pbrAt] = values[0]
        output[pbrAt + VEC4_Y] = values[1]
        unlit = values[VEC4_W] > FLAG_ROUNDING
    } else {
        output[pbrAt] = DEFAULT_METALLIC_FACTOR
        output[pbrAt + VEC4_Y] = SKINNED_BARE_ROUGHNESS
        unlit = false
    }
    output[pbrAt + VEC4_Z] = alphaCutoff
    val blendCode = if (unlit) TexturedBlend.Unlit.code else TexturedBlend.Covers.code
    output[pbrAt + VEC4_W] = PbrChannelMask.encode(blendCode, channelMask)
    return output
}

/** An unlit material skips shading; otherwise an [additive] draw adds unlit unless [litWhenAdditive] is set, and any other covers. */
private fun texturedBlend(additive: Boolean, litWhenAdditive: Boolean, unlit: Boolean): TexturedBlend = when {
    unlit -> TexturedBlend.Unlit
    !additive -> TexturedBlend.Covers
    litWhenAdditive -> TexturedBlend.AddsLit
    else -> TexturedBlend.AddsUnlit
}

private fun authoredShadingFlags(litWhenAdditive: Boolean, unlit: Boolean): Float =
    ((if (litWhenAdditive) FLAG_LIT_WHEN_ADDITIVE else 0) or (if (unlit) FLAG_UNLIT else 0)).toFloat()

/** Authored bit flags packed into `pbrFactors.w` before [texturedMaterialPayload] stamps [TexturedBlend]. */
private const val FLAG_LIT_WHEN_ADDITIVE = 1
private const val FLAG_UNLIT = 2
private const val FLAG_ROUNDING = 0.5f

/** `SkinnedMaterialLayout`'s `pbrFactors.w` when the material is unlit; `0f` when lit. */
private const val SKINNED_UNLIT = 1f

/** Default roughness for bare-palette skinned draws (matches `skinnedDrawBlockFloats`). */
private const val SKINNED_BARE_ROUGHNESS = 1f

/** The factor fields a textured payload carried before texture animation. */
internal val FACTOR_FLOATS =
    UniformFields.PbrFactors.floats + UniformFields.BaseColorFactor.floats + UniformFields.EmissiveFactor.floats

/** Copies [count] floats from [source] at [sourceOffset] into [destination] at [destOffset] without `copyInto` (#1621). */
private fun copyFloatRange(
    source: FloatArray,
    destination: FloatArray,
    count: Int,
    sourceOffset: Int = 0,
    destOffset: Int = 0,
) {
    var index = 0
    while (index < count) {
        destination[destOffset + index] = source[sourceOffset + index]
        index += 1
    }
}

private const val VEC4_Y = 1
private const val VEC4_Z = 2
private const val VEC4_W = 3
internal val TEXTURED_PBR_FACTORS_AT = MaterialUniformLayouts.PbrTexturedMaterial.offsetOf(UniformFields.PbrFactors)
internal val TEXTURED_EMISSIVE_AT = MaterialUniformLayouts.PbrTexturedMaterial.offsetOf(UniformFields.EmissiveFactor)
internal val TEXTURED_FRAMES_AT = MaterialUniformLayouts.PbrTexturedMaterial.offsetOf(UniformFields.TextureFrames)
internal val TEXTURED_SCROLL_AT = MaterialUniformLayouts.PbrTexturedMaterial.offsetOf(UniformFields.TextureScroll)

/** A textured material that declares no factors: packed once, never rebuilt per draw (#1742). */
private val DEFAULT_PBR_TEXTURED_MATERIAL = UniformWriter(MaterialUniformLayouts.PbrTexturedMaterial)
    .put(UniformFields.PbrFactors, DEFAULT_METALLIC_FACTOR, DEFAULT_ROUGHNESS_FACTOR, 0f, 0f)
    .put(UniformFields.BaseColorFactor, DEFAULT_BASE_COLOR_FACTOR)
    .put(UniformFields.EmissiveFactor, DEFAULT_EMISSIVE_FACTOR)
    .putTextureAnimation(TextureAnimation.None)
    .build()

private fun pbrMaterialPayload(values: FloatArray, into: FloatArray? = null): FloatArray {
    val layout = MaterialUniformLayouts.PbrMaterial
    val output = into ?: FloatArray(layout.total)
    copyPbrMaterialPayloadInto(values, output, 0)
    return output
}

/** Copies the untextured PBR material factors for [values] directly into [destination] at [offset], allocating nothing. */
internal fun copyPbrMaterialPayloadInto(values: FloatArray, destination: FloatArray, offset: Int) {
    val total = MaterialUniformLayouts.PbrMaterial.total
    val source = if (values.size >= total) values else DEFAULT_PBR_MATERIAL
    copyFloatRange(source, destination, total, destOffset = offset)
}

/**
 * A material that declares no factors: packed once, not by a new writer for every draw that has none,
 * which is every lit draw of a plain material, every frame (#1742). Only ever copied out.
 */
private val DEFAULT_PBR_MATERIAL = UniformWriter(MaterialUniformLayouts.PbrMaterial)
    .put(UniformFields.PbrFactors, DEFAULT_METALLIC, DEFAULT_ROUGHNESS, 0f, 0f)
    .build()

/**
 * The scene state every draw in a frame shares: lighting, where the eye is, the fog and the
 * exposure.
 *
 * Grouped because they always travel together and never vary per draw -- the uniform writers
 * below took them as three flat parameters, and each new shared field made every writer's
 * signature one longer. [fog] is a `FloatArray` rather than a colour because it is renderer-wide
 * state living on each backend's own `Renderer`, already packed by the time it reaches here.
 *
 * @property light Primary scene light uniform parameters.
 * @property cameraEye World-space position of the camera eye.
 * @property fog Pre-packed renderer fog parameters.
 * @property cameraForward World-space normalized camera forward direction vector.
 * @property exposure Radiance multiplier applied before tone mapping.
 */
class SceneFrameUniforms(
    val light: SceneLightUniforms,
    val cameraEye: Vec3f,
    val fog: FloatArray,
    val cameraForward: Vec3f,
    val exposure: Float = 1f,
) {
    /** Retains the original constructor for callers without explicit camera-forward metadata. */
    constructor(light: SceneLightUniforms, cameraEye: Vec3f, fog: FloatArray) :
        this(light, cameraEye, fog, DEFAULT_CAMERA_FORWARD)
}

/**
 * The complete `textured.wgsl` uniform block for one draw.
 *
 * Both backends assembled this identically, field for field, in their own draw-preparation
 * files -- the exact duplicated decision the RHI boundary exists to remove. A field reordered on
 * one side and not the other produces a correctly-sized buffer full of the wrong numbers, which
 * renders without erroring.
 *
 * Field order is checked against the layout by [UniformWriter] rather than trusted to a comment.
 *
 * @param drawCall The draw whose model matrix and glTF material factors this writes.
 * @param mvp This draw's model-view-projection, already combined by the caller.
 * @param frame This frame's lights, eye position and fog -- `textured.wgsl`'s PBR specular needs
 * the view vector.
 * @return The complete uniform block, sized exactly [MaterialUniformLayouts.PbrTextured].
 */
fun texturedUniforms(
    drawCall: RenderDrawCommand,
    mvp: Mat4,
    frame: SceneFrameUniforms,
): FloatArray = UniformWriter(MaterialUniformLayouts.PbrTextured)
    .put(mvp.data, UniformFields.Mvp)
    .let(frame.light::writeTo)
    .putCascades(GpuShadowCascadeData.UNSHADOWED)
    .putStillModel(drawCall.model)
    .put(UniformFields.CameraPosition, frame.cameraEye)
    .putTexturedMaterialPayload(pbrTexturedMaterialFloats(drawCall))
    .put(frame.fog, UniformFields.FogColor)
    .putDebugView(GpuDebugView.Off, frame.cameraForward)
    .putCameraForward(frame.cameraForward, GpuShadowCascadeData.UNSHADOWED)
    .put(UniformFields.Exposure, frame.exposure, 0f, 0f, 0f)
    .build()

/** Packs the unshadowed textured PBR block from the backend-neutral draw payload. The light
 * payload is the frame block produced by [sceneLightUniforms]: directional lanes followed by
 * point-light position and colour slots. Keeping this here prevents Vulkan and WebGPU from
 * independently assembling a shorter, invalid prefix of the textured layout. [additive] marks a
 * draw blended additively, which the shader leaves unlit unless [extraUniformFloats] asks to stay
 * lit (see [TexturedBlend]). */
@Suppress("LongParameterList") // One argument per draw input the block holds; DrawUniformPacking names each.
fun texturedUniforms(
    mvp: Mat4,
    model: Mat4,
    lightPayload: FloatArray,
    extraUniformFloats: FloatArray,
    cameraEye: Vec3f,
    fogColor: Color,
    fogDensity: Float,
    alphaCutoff: Float = 0f,
    debugView: GpuDebugView = GpuDebugView.Off,
    cameraForward: Vec3f = DEFAULT_CAMERA_FORWARD,
    timeSeconds: Float = 0f,
    shadowCascades: GpuShadowCascadeData = GpuShadowCascadeData.UNSHADOWED,
    exposure: Float = 1f,
    additive: Boolean = false,
): FloatArray = packTexturedUniforms(
    mvp = mvp,
    model = model,
    lightPayload = lightPayload,
    extraUniformFloats = extraUniformFloats,
    cameraEye = cameraEye,
    fogColor = fogColor,
    fogDensity = fogDensity,
    alphaCutoff = alphaCutoff,
    debugView = debugView,
    cameraForward = cameraForward,
    timeSeconds = timeSeconds,
    shadowCascades = shadowCascades,
    exposure = exposure,
    additive = additive,
    writers = null,
)

/**
 * Packs the textured PBR whole block, reusing [writers]' writer, cascade buffers, and material
 * payload buffer when provided so moving draws allocate nothing on the whole-block path (#1742).
 */
@Suppress("LongParameterList")
internal fun packTexturedUniforms(
    mvp: Mat4,
    model: Mat4,
    lightPayload: FloatArray,
    extraUniformFloats: FloatArray,
    cameraEye: Vec3f,
    fogColor: Color,
    fogDensity: Float,
    alphaCutoff: Float,
    debugView: GpuDebugView,
    cameraForward: Vec3f,
    timeSeconds: Float,
    shadowCascades: GpuShadowCascadeData,
    exposure: Float,
    additive: Boolean,
    writers: DrawBlockWriters?,
): FloatArray = (writers?.pbrTexturedWhole?.reset() ?: UniformWriter(MaterialUniformLayouts.PbrTextured))
    .put(mvp.data, UniformFields.Mvp)
    .put(lightPayload, 0, UniformFields.LightDirection, UniformFields.LightColor)
    .put(
        lightPayload,
        SCENE_LIGHT_POINTS_AT,
        UniformFields.PointLightPositions,
        UniformFields.PointLightColors,
    )
    .putCascades(shadowCascades, writers)
    .putStillModel(model)
    .put(UniformFields.CameraPosition, cameraEye)
    .putTexturedMaterialPayload(
        texturedMaterialPayload(extraUniformFloats, alphaCutoff, additive, timeSeconds, into = writers?.texturedPayload),
    )
    .put(UniformFields.FogColor, fogColor.r, fogColor.g, fogColor.b, fogDensity)
    .putDebugView(debugView, cameraForward)
    .putCameraForward(cameraForward, shadowCascades)
    .put(UniformFields.Exposure, exposure, 0f, 0f, 0f)
    .build()

/** Writes the five textured material fields without allocating a vararg `UniformField[]` (#1742). */
internal fun UniformWriter.putTexturedMaterialPayload(payload: FloatArray): UniformWriter = this
    .put(payload, TEXTURED_PBR_FACTORS_AT, UniformFields.PbrFactors, UniformFields.BaseColorFactor)
    .put(payload, TEXTURED_EMISSIVE_AT, UniformFields.EmissiveFactor, UniformFields.TextureFrames)
    .put(payload, TEXTURED_SCROLL_AT, UniformFields.TextureScroll)

/** Fills [destination] with [cascades]' padded view-projection matrices, allocating nothing. */
internal fun fillCascadeMatrices(cascades: GpuShadowCascadeData, destination: FloatArray): FloatArray {
    val field = UniformFields.CascadeViewProjections
    val last = cascades.count - 1
    for (index in 0 until com.awakekt.awake.render.renderer.MAX_SHADOW_CASCADES) {
        field.writeMat4Element(destination, index, cascades.viewProjections[minOf(index, last)])
    }
    return destination
}

/** Fills [destination] with [cascades]' padded depth-scale vectors, allocating nothing. */
internal fun fillCascadeDepthScales(cascades: GpuShadowCascadeData, destination: FloatArray): FloatArray {
    val field = UniformFields.CascadeDepthScales
    val last = cascades.count - 1
    for (index in 0 until com.awakekt.awake.render.renderer.MAX_SHADOW_CASCADES) {
        val cascade = minOf(index, last)
        field.writeVec4Element(
            destination = destination,
            index = index,
            x = cascades.depthScales[cascade],
            y = cascades.worldExtents[cascade],
            z = cascades.splitDistances[cascade],
            w = cascades.blendStartDistances[cascade],
        )
    }
    return destination
}

/** The sun's cascades, packed into [writers]' scratch buffers when provided. */
private fun UniformWriter.putCascades(cascades: GpuShadowCascadeData, writers: DrawBlockWriters? = null): UniformWriter {
    val matrices = if (writers != null) fillCascadeMatrices(cascades, writers.cascadeMatrices) else cascades.matrixFloats()
    val scales = if (writers != null) fillCascadeDepthScales(cascades, writers.cascadeDepthScales) else cascades.depthScaleFloats()
    return this
        .put(matrices, UniformFields.CascadeViewProjections)
        .put(scales, UniformFields.CascadeDepthScales)
}

/** [model] with no vertex animation: the textured shader draws the mesh still, so its shadow is still too. */
private fun UniformWriter.putStillModel(model: Mat4): UniformWriter = this
    .put(model.data, UniformFields.Model)
    .put(UniformFields.VertexAnimation, 0f, 0f, 0f, 0f)

/** `cameraForward.w` is the cascade count, 0 when nothing casts. */
private fun UniformWriter.putCameraForward(cameraForward: Vec3f, cascades: GpuShadowCascadeData): UniformWriter =
    put(UniformFields.CameraForward, cameraForward, cascades.countAndFade)

/** Packs the ordinary untextured lit block. A draw with PBR factors uses [Lit]; a plain draw
 * uses [Primary]. The source payload may contain the textured superset, so only the four
 * directional lanes and the four PBR lanes are consumed for the smaller block. */
fun litUniforms(
    mvp: Mat4,
    lightPayload: FloatArray,
    extraUniformFloats: FloatArray,
    usePbrFactors: Boolean,
): FloatArray = packLitUniforms(mvp, lightPayload, extraUniformFloats, usePbrFactors, writers = null)

/** Packs the untextured lit block into [writers] when provided, allocating nothing per draw (#1742). */
internal fun packLitUniforms(
    mvp: Mat4,
    lightPayload: FloatArray,
    extraUniformFloats: FloatArray,
    usePbrFactors: Boolean,
    writers: DrawBlockWriters?,
): FloatArray {
    val writer = if (usePbrFactors) {
        writers?.litWhole?.reset() ?: UniformWriter(MaterialUniformLayouts.Lit)
    } else {
        writers?.primaryWhole?.reset() ?: UniformWriter(MaterialUniformLayouts.Primary)
    }
    writer
        .put(mvp.data, UniformFields.Mvp)
        .put(lightPayload, UniformFields.LightDirection, UniformFields.LightColor)
    if (usePbrFactors) {
        writer.putPbrFactors(extraUniformFloats)
    }
    return writer.build()
}

private fun UniformWriter.putPbrFactors(values: FloatArray): UniformWriter {
    val layout = MaterialUniformLayouts.PbrMaterial
    if (values.size >= layout.total) {
        return put(values, PBR_FACTORS_AT, UniformFields.PbrFactors)
    }
    return put(UniformFields.PbrFactors, DEFAULT_METALLIC, DEFAULT_ROUGHNESS, 0f, 0f)
}

/**
 * The complete `lit_shadow.wgsl` uniform block for one draw.
 *
 * The lit path's counterpart to [texturedUniforms], and here for the same reason: it was written
 * inline in Vulkan's own draw preparation, so the backend knew an authored shader's block field
 * by field. A field reordered in the shader and not here produces a correctly-sized buffer full
 * of the wrong numbers, which renders without erroring -- that is exactly how this shader's
 * shadows broke once already.
 *
 * Field order is checked against the layout by [UniformWriter] rather than trusted to a comment.
 *
 * @param drawCall The draw whose model matrix and material factors this writes.
 * @param mvp This draw's model-view-projection, already combined by the caller.
 * @param cascades This frame's shadow cascades -- the matrices a fragment projects into to
 * sample the shadow map, and the distances that decide which one it uses. Per frame, not per
 * draw: the same set goes into every draw's block.
 * @param frame This frame's lights, eye position and fog.
 * @return The complete uniform block, sized exactly [MaterialUniformLayouts.LitShadow].
 */
fun litShadowUniforms(
    drawCall: RenderDrawCommand,
    mvp: Mat4,
    cascades: ShadowCascadeUniforms,
    frame: SceneFrameUniforms,
): FloatArray = UniformWriter(MaterialUniformLayouts.LitShadow)
    .put(mvp.data, UniformFields.Mvp)
    .let(frame.light::writeTo)
    .put(cascades.matrixFloats(), UniformFields.CascadeViewProjections)
    .put(cascades.depthScaleFloats(), UniformFields.CascadeDepthScales)
    .put(drawCall.model.data, UniformFields.Model)
    .put(UniformFields.VertexAnimation, drawCall.vertexAnimation, vertexAnimationClock(drawCall.vertexAnimation, drawCall.timeSeconds))
    .put(UniformFields.CameraPosition, frame.cameraEye)
    .put(UniformFields.CameraForward, frame.cameraForward, cascades.countAndFade)
    .put(pbrMaterialFloats(drawCall), UniformFields.Material)
    .put(frame.fog, UniformFields.FogColor)
    .putDebugView(GpuDebugView.Off, frame.cameraForward)
    .put(UniformFields.Exposure, frame.exposure, 0f, 0f, 0f)
    .build()

private val DEFAULT_CAMERA_FORWARD = Vec3f(0f, 0f, -1f)
private val SCENE_LIGHT_POINTS_AT = MaterialUniformLayouts.SceneLight.offsetOf(UniformFields.PointLightPositions)
private val PBR_FACTORS_AT = MaterialUniformLayouts.PbrMaterial.offsetOf(UniformFields.PbrFactors)
