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
import com.awakekt.awake.render.renderer.UniformFields
import com.awakekt.awake.render.renderer.UniformWriter

/** Packs the same ABI from backend-owned source adapter data. */
@Suppress("LongParameterList")
fun gpuLitShadowUniforms(
    transform: Mat4,
    extraUniformFloats: FloatArray,
    vertexAnimation: Vec3f,
    timeSeconds: Float,
    mvp: Mat4,
    lightPayload: FloatArray,
    cascades: ShadowCascadeUniforms,
    cameraEye: Vec3f,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
): FloatArray = gpuLitShadowUniforms(
    transform = transform,
    extraUniformFloats = extraUniformFloats,
    vertexAnimation = vertexAnimation,
    timeSeconds = timeSeconds,
    mvp = mvp,
    lightPayload = lightPayload,
    cascades = cascades,
    cameraEye = cameraEye,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = DEFAULT_CAMERA_FORWARD,
)

/**
 * Packs the lit-shadow block with an explicit camera direction for cascade selection.
 *
 * Most of the block is the frame's -- lights, shadow cascades, camera, fog, debug view -- and is
 * the same for every draw. That part is packed once per frame and copied; only the draw's own
 * matrices, vertex animation and material are written per draw.
 */
@Suppress("LongParameterList")
fun gpuLitShadowUniforms(
    transform: Mat4,
    extraUniformFloats: FloatArray,
    vertexAnimation: Vec3f,
    timeSeconds: Float,
    mvp: Mat4,
    lightPayload: FloatArray,
    cascades: ShadowCascadeUniforms,
    cameraEye: Vec3f,
    fogColor: Color = Color.Black,
    fogDensity: Float = 0f,
    cameraForward: Vec3f,
    debugView: GpuDebugView = GpuDebugView.Off,
    exposure: Float = 1f,
): FloatArray = packGpuLitShadowUniforms(
    transform = transform,
    extraUniformFloats = extraUniformFloats,
    vertexAnimation = vertexAnimation,
    timeSeconds = timeSeconds,
    mvp = mvp,
    lightPayload = lightPayload,
    cascades = cascades,
    cameraEye = cameraEye,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
    into = null,
)

/**
 * Packs the lit-shadow block into [into] when supplied (allocating nothing per draw), or into a
 * fresh [FloatArray] otherwise (#1742).
 */
@Suppress("LongParameterList")
internal fun packGpuLitShadowUniforms(
    transform: Mat4,
    extraUniformFloats: FloatArray,
    vertexAnimation: Vec3f,
    timeSeconds: Float,
    mvp: Mat4,
    lightPayload: FloatArray,
    cascades: ShadowCascadeUniforms,
    cameraEye: Vec3f,
    fogColor: Color,
    fogDensity: Float,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
    into: FloatArray?,
): FloatArray {
    val shared = LitShadowFrameFields.shared(
        lightPayload = lightPayload,
        cascades = cascades,
        cameraEye = cameraEye,
        fogColor = fogColor,
        fogDensity = fogDensity,
        cameraForward = cameraForward,
        debugView = debugView,
        exposure = exposure,
    )
    val out = into ?: FloatArray(shared.size)
    out.putFloats(0, shared)
    out.putFloats(MVP_AT, mvp.data)
    out.putFloats(MODEL_AT, transform.data)
    out[ANIMATION_AT] = vertexAnimation.x
    out[ANIMATION_AT + 1] = vertexAnimation.y
    out[ANIMATION_AT + 2] = vertexAnimation.z
    out[ANIMATION_AT + VEC4_W] = vertexAnimationClock(vertexAnimation, timeSeconds)
    copyPbrMaterialPayloadInto(extraUniformFloats, out, MATERIAL_AT)
    return out
}

/** The whole lit-shadow block, field by field. The per-draw fields hold whatever the caller passes. */
@Suppress("LongParameterList")
internal fun packLitShadowBlock(
    transform: Mat4,
    extraUniformFloats: FloatArray,
    vertexAnimation: Vec3f,
    timeSeconds: Float,
    mvp: Mat4,
    lightPayload: FloatArray,
    cascades: ShadowCascadeUniforms,
    cameraEye: Vec3f,
    fogColor: Color,
    fogDensity: Float,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
): FloatArray = packLitShadowBlockInto(
    writer = UniformWriter(MaterialUniformLayouts.LitShadow),
    lightScratch = FloatArray(MaterialUniformLayouts.SceneLight.total),
    materialScratch = FloatArray(MaterialUniformLayouts.PbrMaterial.total),
    cascadeMatrices = FloatArray(UniformFields.CascadeViewProjections.floats),
    cascadeDepthScales = FloatArray(UniformFields.CascadeDepthScales.floats),
    transform = transform,
    extraUniformFloats = extraUniformFloats,
    vertexAnimation = vertexAnimation,
    timeSeconds = timeSeconds,
    mvp = mvp,
    lightPayload = lightPayload,
    cascades = cascades,
    cameraEye = cameraEye,
    fogColor = fogColor,
    fogDensity = fogDensity,
    cameraForward = cameraForward,
    debugView = debugView,
    exposure = exposure,
)

@Suppress("LongParameterList")
private fun packLitShadowBlockInto(
    writer: UniformWriter,
    lightScratch: FloatArray,
    materialScratch: FloatArray,
    cascadeMatrices: FloatArray,
    cascadeDepthScales: FloatArray,
    transform: Mat4,
    extraUniformFloats: FloatArray,
    vertexAnimation: Vec3f,
    timeSeconds: Float,
    mvp: Mat4,
    lightPayload: FloatArray,
    cascades: ShadowCascadeUniforms,
    cameraEye: Vec3f,
    fogColor: Color,
    fogDensity: Float,
    cameraForward: Vec3f,
    debugView: GpuDebugView,
    exposure: Float,
): FloatArray {
    val light = paddedLightPayload(lightPayload, lightScratch)
    copyPbrMaterialPayloadInto(extraUniformFloats, materialScratch, 0)
    return writer.reset()
        .put(mvp.data, UniformFields.Mvp)
        .put(
            light,
            LIGHT_DIRECTION_AT,
            UniformFields.LightDirection,
            UniformFields.LightColor,
        )
        .put(
            light,
            LIGHT_POINT_POSITIONS_AT,
            UniformFields.PointLightPositions,
            UniformFields.PointLightColors,
        )
        .put(fillCascadeMatrices(cascades, cascadeMatrices), UniformFields.CascadeViewProjections)
        .put(fillCascadeDepthScales(cascades, cascadeDepthScales), UniformFields.CascadeDepthScales)
        .put(transform.data, UniformFields.Model)
        .put(UniformFields.VertexAnimation, vertexAnimation, vertexAnimationClock(vertexAnimation, timeSeconds))
        .put(UniformFields.CameraPosition, cameraEye)
        .put(UniformFields.CameraForward, cameraForward, cascades.countAndFade)
        .put(materialScratch, UniformFields.Material)
        .put(UniformFields.FogColor, fogColor.r, fogColor.g, fogColor.b, fogDensity)
        .putDebugView(debugView, cameraForward)
        .put(UniformFields.Exposure, exposure, 0f, 0f, 0f)
        .build()
}

private fun paddedLightPayload(lightPayload: FloatArray, scratch: FloatArray): FloatArray {
    if (lightPayload.size >= scratch.size) return lightPayload
    var i = 0
    while (i < lightPayload.size) {
        scratch[i] = lightPayload[i]
        i += 1
    }
    scratch.fill(0f, lightPayload.size, scratch.size)
    return scratch
}

/**
 * The frame's share of the lit-shadow block, packed once and reused while its inputs hold.
 *
 * Keyed on the light block and cascade set by identity -- the scene compiler builds each once per
 * frame and every draw of that frame passes the same ones -- and on the camera, fog and debug view
 * by value. Render thread only, like the rest of draw preparation.
 */
private object LitShadowFrameFields {
    private var light: FloatArray? = null
    private var cascades: ShadowCascadeUniforms? = null
    private val eye = Vec3f(0f, 0f, 0f)
    private val forward = Vec3f(0f, 0f, 0f)
    private var fogColor: Color? = null
    private var fogDensity = 0f
    private var debugView: GpuDebugView? = null
    private var exposure = 0f
    private val writer = UniformWriter(MaterialUniformLayouts.LitShadow)
    private val lightScratch = FloatArray(MaterialUniformLayouts.SceneLight.total)
    private val materialScratch = FloatArray(MaterialUniformLayouts.PbrMaterial.total)
    private val cascadeMatrices = FloatArray(UniformFields.CascadeViewProjections.floats)
    private val cascadeDepthScales = FloatArray(UniformFields.CascadeDepthScales.floats)
    private var block = FloatArray(0)
    private val identity = Mat4()
    private val stillAnimation = Vec3f(0f, 0f, 0f)

    @Suppress("LongParameterList", "ComplexCondition")
    fun shared(
        lightPayload: FloatArray,
        cascades: ShadowCascadeUniforms,
        cameraEye: Vec3f,
        fogColor: Color,
        fogDensity: Float,
        cameraForward: Vec3f,
        debugView: GpuDebugView,
        exposure: Float,
    ): FloatArray {
        if (light === lightPayload &&
            this.cascades === cascades &&
            eye == cameraEye &&
            forward == cameraForward &&
            this.fogColor == fogColor &&
            this.fogDensity == fogDensity &&
            this.debugView == debugView &&
            this.exposure == exposure
        ) {
            return block
        }
        block = packLitShadowBlockInto(
            writer = writer,
            lightScratch = lightScratch,
            materialScratch = materialScratch,
            cascadeMatrices = cascadeMatrices,
            cascadeDepthScales = cascadeDepthScales,
            transform = identity,
            extraUniformFloats = EMPTY_EXTRAS,
            vertexAnimation = stillAnimation,
            timeSeconds = 0f,
            mvp = identity,
            lightPayload = lightPayload,
            cascades = cascades,
            cameraEye = cameraEye,
            fogColor = fogColor,
            fogDensity = fogDensity,
            cameraForward = cameraForward,
            debugView = debugView,
            exposure = exposure,
        )
        light = lightPayload
        this.cascades = cascades
        eye.set(cameraEye)
        forward.set(cameraForward)
        this.fogColor = fogColor
        this.fogDensity = fogDensity
        this.debugView = debugView
        this.exposure = exposure
        return block
    }
}

private val DEFAULT_CAMERA_FORWARD = Vec3f(0f, 0f, -1f)
private val EMPTY_EXTRAS = FloatArray(0)
private const val VEC4_W = 3
private val MVP_AT = MaterialUniformLayouts.LitShadow.offsetOf(UniformFields.Mvp)
private val MODEL_AT = MaterialUniformLayouts.LitShadow.offsetOf(UniformFields.Model)
private val ANIMATION_AT = MaterialUniformLayouts.LitShadow.offsetOf(UniformFields.VertexAnimation)
private val MATERIAL_AT = MaterialUniformLayouts.LitShadow.offsetOf(UniformFields.Material)
private val LIGHT_DIRECTION_AT = MaterialUniformLayouts.SceneLight.offsetOf(UniformFields.LightDirection)
private val LIGHT_POINT_POSITIONS_AT = MaterialUniformLayouts.SceneLight.offsetOf(UniformFields.PointLightPositions)
