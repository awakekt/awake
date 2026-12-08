/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.times
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.passes.uniforms.DEFAULT_BASE_COLOR_FACTOR
import com.awakekt.awake.render.passes.uniforms.DEFAULT_EMISSIVE_FACTOR
import com.awakekt.awake.render.passes.uniforms.DrawBlockWriters
import com.awakekt.awake.render.passes.uniforms.DrawUniformPlan
import com.awakekt.awake.render.passes.uniforms.InstancedUniformLayout
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.ParticleExtraFields
import com.awakekt.awake.render.passes.uniforms.ParticleExtraUniformLayout
import com.awakekt.awake.render.passes.uniforms.ParticleUniformLayout
import com.awakekt.awake.render.passes.uniforms.SpriteFields
import com.awakekt.awake.render.passes.uniforms.SpriteUniformLayout
import com.awakekt.awake.render.passes.uniforms.TrailFields
import com.awakekt.awake.render.passes.uniforms.TrailUniformLayout
import com.awakekt.awake.render.passes.uniforms.WorldTextFields
import com.awakekt.awake.render.passes.uniforms.WorldTextUniformLayout
import com.awakekt.awake.render.passes.uniforms.blendsAdditively
import com.awakekt.awake.render.passes.uniforms.drawUniformPlan
import com.awakekt.awake.render.passes.uniforms.packGpuLitShadowUniforms
import com.awakekt.awake.render.passes.uniforms.packLitUniforms
import com.awakekt.awake.render.passes.uniforms.packTexturedUniforms
import com.awakekt.awake.render.passes.uniforms.putDebugView
import com.awakekt.awake.render.passes.uniforms.sceneCoverageCutoff
import com.awakekt.awake.render.pipeline.InstancedDrawKind
import com.awakekt.awake.render.renderer.SkinnedFields
import com.awakekt.awake.render.renderer.SkinnedMaterialLayout
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.render.renderer.UniformLayout
import com.awakekt.awake.render.renderer.UniformWriter

/**
 * The shared draw-preparation policy used by every backend.
 *
 * A backend still decides which native pipeline, buffer and binding to allocate. It must not
 * decide which shader ABI to write, or assemble a subtly different prefix of the same block.
 * Keeping this in `render:passes` makes the source packet the only input to that decision.
 */
@Suppress("LongParameterList")
fun RenderDrawCommand.uniformFloats(
    materialUniformFloatCount: Int,
    viewProjection: Mat4,
    cameraEye: Vec3f,
    lightPayload: FloatArray,
    shadowCascades: GpuShadowCascadeData? = null,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
): FloatArray = uniformFloats(
    materialUniformFloatCount = materialUniformFloatCount,
    viewProjection = viewProjection,
    cameraEye = cameraEye,
    lightPayload = lightPayload,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = DEFAULT_CAMERA_FORWARD,
)

/** Packs uniforms with an explicit camera direction for stable cascade selection. */
@Suppress("LongParameterList")
fun RenderDrawCommand.uniformFloats(
    materialUniformFloatCount: Int,
    viewProjection: Mat4,
    cameraEye: Vec3f,
    lightPayload: FloatArray,
    shadowCascades: GpuShadowCascadeData? = null,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
    cameraForward: Vec3f,
    debugView: GpuDebugView = GpuDebugView.Off,
    exposure: Float = 1f,
    alphaToCoverageEnabled: Boolean = false,
): FloatArray = packUniformFloats(
    materialUniformFloatCount = materialUniformFloatCount,
    viewProjection = viewProjection,
    cameraEye = cameraEye,
    lightPayload = lightPayload,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
    alphaToCoverageEnabled = alphaToCoverageEnabled,
    writers = null,
)

/**
 * Packs a whole-block uniform payload into [writers]' reusable arrays rather than allocating a new
 * `Mat4`, [UniformWriter], and material/cascade arrays on every draw (#1742).
 *
 * The returned array belongs to [writers] and is overwritten by the next pack of the same layout;
 * callers must copy or stage it before packing another draw (see [DrawBlockWriters]).
 */
@Suppress("LongParameterList")
fun RenderDrawCommand.uniformFloats(
    materialUniformFloatCount: Int,
    viewProjection: Mat4,
    cameraEye: Vec3f,
    lightPayload: FloatArray,
    shadowCascades: GpuShadowCascadeData?,
    fogColor: Color,
    fogDensity: Float,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
    alphaToCoverageEnabled: Boolean,
    writers: DrawBlockWriters,
): FloatArray = packUniformFloats(
    materialUniformFloatCount = materialUniformFloatCount,
    viewProjection = viewProjection,
    cameraEye = cameraEye,
    lightPayload = lightPayload,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
    alphaToCoverageEnabled = alphaToCoverageEnabled,
    writers = writers,
)

@Suppress("LongParameterList")
private fun RenderDrawCommand.packUniformFloats(
    materialUniformFloatCount: Int,
    viewProjection: Mat4,
    cameraEye: Vec3f,
    lightPayload: FloatArray,
    shadowCascades: GpuShadowCascadeData?,
    fogColor: Color,
    fogDensity: Float,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
    alphaToCoverageEnabled: Boolean,
    writers: DrawBlockWriters?,
): FloatArray {
    val mvp = if (writers != null) Mat4.multiplyInPlace(model, viewProjection, writers.mvpScratch) else model * viewProjection
    val plan = drawUniformPlan(mesh.format, materialUniformFloatCount, hasShadowCascades = shadowCascades != null)
    val cascades = shadowCascades ?: GpuShadowCascadeData.UNSHADOWED
    val cutoff = sceneCoverageCutoff(alphaToCoverageEnabled)
    val packed = when (plan) {
        DrawUniformPlan.LitShadow -> packGpuLitShadowUniforms(
            model, extraUniformFloats, vertexAnimation, timeSeconds, mvp, lightPayload, cascades,
            cameraEye, fogColor, fogDensity, cameraForward, debugView, exposure, writers?.litShadowWhole,
        )
        DrawUniformPlan.Sprite, DrawUniformPlan.WorldText, DrawUniformPlan.Trail ->
            unlitUniforms(plan, mvp, extraUniformFloats, writers)
        DrawUniformPlan.Skinned -> skinnedUniforms(
            mvp, model, extraUniformFloats, cutoff, exposure, lightPayload, cameraEye, debugView, cameraForward, writers,
        )
        DrawUniformPlan.TexturedPbr -> packTexturedUniforms(
            mvp, model, lightPayload, extraUniformFloats, cameraEye, fogColor, fogDensity,
            cutoff, debugView, cameraForward, timeSeconds, cascades, exposure, blendsAdditively, writers,
        )
        DrawUniformPlan.Lit -> packLitUniforms(
            mvp,
            lightPayload,
            extraUniformFloats,
            materialUniformFloatCount >= MaterialUniformLayouts.Lit.total,
            writers,
        )
    }
    val fadeBlock = when (plan) {
        DrawUniformPlan.LitShadow -> MaterialUniformLayouts.LitShadow
        DrawUniformPlan.TexturedPbr -> MaterialUniformLayouts.PbrTextured
        DrawUniformPlan.Skinned -> SkinnedUniformLayout
        else -> null
    }
    return withFade(packed, fadeBlock)
}

private fun unlitUniforms(
    plan: DrawUniformPlan,
    mvp: Mat4,
    extraUniformFloats: FloatArray,
    writers: DrawBlockWriters?,
): FloatArray = when (plan) {
    DrawUniformPlan.Sprite -> (writers?.spriteWhole?.reset() ?: UniformWriter(SpriteUniformLayout))
        .put(mvp.data, UniformFields.Mvp)
        .put(extraUniformFloats, SpriteFields.UvTransform, SpriteFields.Tint)
    DrawUniformPlan.WorldText -> (writers?.worldTextWhole?.reset() ?: UniformWriter(WorldTextUniformLayout))
        .put(mvp.data, UniformFields.Mvp)
        .put(extraUniformFloats, WorldTextFields.Tint, WorldTextFields.Field)
    else -> (writers?.trailWhole?.reset() ?: UniformWriter(TrailUniformLayout))
        .put(mvp.data, UniformFields.Mvp)
        .put(extraUniformFloats, TrailFields.Tint)
}.build()

/**
 * Writes this draw's dither fade, `1 - fadeOpacity`, into [layout]'s `Exposure.y`, which the scene
 * shaders discard by. An unfaded draw leaves it at the `0` every packer writes, so it packs exactly
 * as before.
 */
private fun RenderDrawCommand.withFade(packed: FloatArray, layout: UniformLayout?): FloatArray {
    if (layout != null && fadeOpacity < 1f && packed.size >= layout.total) {
        packed[layout.offsetOf(UniformFields.Exposure) + 1] = 1f - fadeOpacity.coerceIn(0f, 1f)
    }
    return packed
}

/** Packs the common MVP/light block used by plain and skinned instanced variants. */
@Suppress("LongParameterList")
fun RenderDrawCommand.instancedUniformFloats(
    kind: InstancedDrawKind,
    viewProjection: Mat4,
    lightPayload: FloatArray,
    cameraEye: Vec3f = Vec3f.ZERO,
    shadowCascades: GpuShadowCascadeData? = null,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
    materialUniformFloatCount: Int = 0,
): FloatArray = instancedUniformFloats(
    kind = kind,
    viewProjection = viewProjection,
    lightPayload = lightPayload,
    cameraEye = cameraEye,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    materialUniformFloatCount = materialUniformFloatCount,
    cameraForward = DEFAULT_CAMERA_FORWARD,
)

/** Packs instanced uniforms with an explicit camera direction for stable cascade selection. */
@Suppress("LongParameterList")
fun RenderDrawCommand.instancedUniformFloats(
    kind: InstancedDrawKind,
    viewProjection: Mat4,
    lightPayload: FloatArray,
    cameraEye: Vec3f = Vec3f.ZERO,
    shadowCascades: GpuShadowCascadeData? = null,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
    materialUniformFloatCount: Int = 0,
    cameraForward: Vec3f,
    debugView: GpuDebugView = GpuDebugView.Off,
    exposure: Float = 1f,
    alphaToCoverageEnabled: Boolean = false,
): FloatArray = packInstancedUniformFloats(
    kind = kind,
    viewProjection = viewProjection,
    lightPayload = lightPayload,
    cameraEye = cameraEye,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    materialUniformFloatCount = materialUniformFloatCount,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
    alphaToCoverageEnabled = alphaToCoverageEnabled,
    writers = null,
)

/**
 * Packs an instanced whole-block uniform payload into [writers]' reusable arrays rather than
 * allocating per draw (#1742).
 *
 * The returned array belongs to [writers] and is overwritten by the next pack of the same layout;
 * callers must copy or stage it before packing another draw (see [DrawBlockWriters]).
 */
@Suppress("LongParameterList")
fun RenderDrawCommand.instancedUniformFloats(
    kind: InstancedDrawKind,
    viewProjection: Mat4,
    lightPayload: FloatArray,
    cameraEye: Vec3f,
    shadowCascades: GpuShadowCascadeData?,
    fogColor: Color,
    fogDensity: Float,
    materialUniformFloatCount: Int,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
    alphaToCoverageEnabled: Boolean,
    writers: DrawBlockWriters,
): FloatArray = packInstancedUniformFloats(
    kind = kind,
    viewProjection = viewProjection,
    lightPayload = lightPayload,
    cameraEye = cameraEye,
    shadowCascades = shadowCascades,
    fogColor = fogColor,
    fogDensity = fogDensity,
    materialUniformFloatCount = materialUniformFloatCount,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
    alphaToCoverageEnabled = alphaToCoverageEnabled,
    writers = writers,
)

@Suppress("LongParameterList")
private fun RenderDrawCommand.packInstancedUniformFloats(
    kind: InstancedDrawKind,
    viewProjection: Mat4,
    lightPayload: FloatArray,
    cameraEye: Vec3f,
    shadowCascades: GpuShadowCascadeData?,
    fogColor: Color,
    fogDensity: Float,
    materialUniformFloatCount: Int,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
    alphaToCoverageEnabled: Boolean,
    writers: DrawBlockWriters?,
): FloatArray = when (kind) {
    InstancedDrawKind.Particle -> (writers?.particleWhole?.reset() ?: UniformWriter(ParticleUniformLayout))
        .put(viewProjection.data, UniformFields.Mvp)
        .put(extraUniformFloats, 0, ParticleExtraFields.CameraRight, ParticleExtraFields.CameraUp)
        .put(extraUniformFloats, PARTICLE_FRAME_INFO_AT, ParticleExtraFields.FrameInfo)
        .build()

    InstancedDrawKind.Plain,
    InstancedDrawKind.Skinned,
    -> {
        val plan = drawUniformPlan(mesh.format, materialUniformFloatCount, hasShadowCascades = shadowCascades != null)
        if (kind == InstancedDrawKind.Plain && plan == DrawUniformPlan.TexturedPbr) {
            // Each instance carries its own model, so the block's is identity and its mvp the view-projection.
            val packed = packTexturedUniforms(
                mvp = viewProjection,
                model = IDENTITY,
                lightPayload = lightPayload,
                extraUniformFloats = extraUniformFloats,
                cameraEye = cameraEye,
                fogColor = fogColor,
                fogDensity = fogDensity,
                alphaCutoff = sceneCoverageCutoff(alphaToCoverageEnabled),
                debugView = debugView,
                cameraForward = cameraForward,
                timeSeconds = timeSeconds,
                shadowCascades = shadowCascades ?: GpuShadowCascadeData.UNSHADOWED,
                exposure = exposure,
                additive = blendsAdditively,
                writers = writers,
            )
            withFade(packed, MaterialUniformLayouts.PbrTextured)
        } else if (shadowCascades != null || materialUniformFloatCount >= MaterialUniformLayouts.LitShadow.total) {
            val packed = packGpuLitShadowUniforms(
                transform = IDENTITY,
                extraUniformFloats = extraUniformFloats,
                vertexAnimation = vertexAnimation,
                timeSeconds = timeSeconds,
                mvp = viewProjection,
                lightPayload = lightPayload,
                cascades = shadowCascades ?: GpuShadowCascadeData.UNSHADOWED,
                cameraEye = cameraEye,
                cameraForward = cameraForward,
                fogColor = fogColor,
                fogDensity = fogDensity,
                debugView = debugView,
                exposure = exposure,
                into = writers?.litShadowWhole,
            )
            withFade(packed, MaterialUniformLayouts.LitShadow)
        } else {
            val packed = (writers?.instancedWhole?.reset() ?: UniformWriter(InstancedUniformLayout))
                .put(viewProjection.data, UniformFields.Mvp)
                .put(lightPayload, DIRECTIONAL_LIGHT_AT, UniformFields.LightDirection, UniformFields.LightColor)
                .put(UniformFields.Exposure, exposure, 0f, 0f, 0f)
                .build()
            withFade(packed, InstancedUniformLayout)
        }
    }
}

private val DEFAULT_CAMERA_FORWARD = Vec3f(0f, 0f, -1f)
private val IDENTITY = Mat4()
private val SUN_FLOATS = UniformFields.LightDirection.floats + UniformFields.LightColor.floats
private val DIRECTIONAL_LIGHT_AT = MaterialUniformLayouts.SceneLight.offsetOf(UniformFields.LightDirection)
private val POINTS_AT = MaterialUniformLayouts.SceneLight.offsetOf(UniformFields.PointLightPositions)
private val PARTICLE_FRAME_INFO_AT = ParticleExtraUniformLayout.offsetOf(ParticleExtraFields.FrameInfo)
private val SKINNED_BASE_COLOR_AT = SkinnedMaterialLayout.offsetOf(UniformFields.BaseColorFactor)
private val SKINNED_EMISSIVE_AT = SkinnedMaterialLayout.offsetOf(UniformFields.EmissiveFactor)
private val SKINNED_PBR_FACTORS_AT = SkinnedMaterialLayout.offsetOf(UniformFields.PbrFactors)
private const val SKINNED_UNLIT_LANE = 3
private val NO_LIGHTS = FloatArray(0)

/**
 * A skinned draw's block: its palette, tinted by its material's factors when [extras] carries them
 * as [SkinnedMaterialLayout], untinted (glTF's default factors) when it is a palette alone, and the
 * [alphaCutoff] a masked one is cut out below; then the sun and point lights from [lightPayload], the
 * eye and the [debugView] the debug views read.
 */
@Suppress("LongParameterList") // One argument per draw input the block holds.
private fun skinnedUniforms(
    mvp: Mat4,
    model: Mat4,
    extras: FloatArray,
    alphaCutoff: Float,
    exposure: Float,
    lightPayload: FloatArray,
    cameraEye: Vec3f,
    debugView: GpuDebugView,
    cameraForward: Vec3f,
    writers: DrawBlockWriters?,
): FloatArray {
    val writer = (writers?.skinnedWhole?.reset() ?: UniformWriter(SkinnedUniformLayout)).put(mvp.data, UniformFields.Mvp)
    val unlit = if (extras.size == SkinnedMaterialLayout.total) {
        writer
            .put(extras, 0, SkinnedFields.JointPalette)
            .put(model.data, UniformFields.Model)
            .put(extras, SKINNED_BASE_COLOR_AT, UniformFields.BaseColorFactor)
            .put(extras, SKINNED_EMISSIVE_AT, UniformFields.EmissiveFactor)
        extras[SKINNED_PBR_FACTORS_AT + SKINNED_UNLIT_LANE]
    } else {
        writer
            .putPadded(SkinnedFields.JointPalette, extras)
            .put(model.data, UniformFields.Model)
            .put(UniformFields.BaseColorFactor, DEFAULT_BASE_COLOR_FACTOR)
            .put(UniformFields.EmissiveFactor, DEFAULT_EMISSIVE_FACTOR)
        0f
    }
    writer
        .put(UniformFields.PbrFactors, 0f, 0f, alphaCutoff, unlit)
        .put(UniformFields.Exposure, exposure, 0f, 0f, 0f)
    if (lightPayload.size >= SUN_FLOATS) {
        writer.put(lightPayload, UniformFields.LightDirection, UniformFields.LightColor)
    } else {
        writer.put(UniformFields.LightDirection, 0f, 0f, 0f, 0f).put(UniformFields.LightColor, 0f, 0f, 0f, 0f)
    }
    if (lightPayload.size >= MaterialUniformLayouts.SceneLight.total) {
        writer.put(lightPayload, POINTS_AT, UniformFields.PointLightPositions, UniformFields.PointLightColors)
    } else {
        writer.putPadded(UniformFields.PointLightPositions, NO_LIGHTS).putPadded(UniformFields.PointLightColors, NO_LIGHTS)
    }
    return writer
        .put(UniformFields.CameraPosition, cameraEye)
        .putDebugView(debugView, cameraForward)
        .put(SkinnedFields.DebugJoint, debugView.layer.toFloat(), 0f, 0f, 0f)
        .build()
}
