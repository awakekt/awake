/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.shaders.ContentFeatureSource
import com.awakekt.awake.asset.shaders.ShaderSet
import com.awakekt.awake.asset.shaders.spec
import com.awakekt.awake.asset.shaders.stagesFor
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.invertInto
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.passes.ContentFeature
import com.awakekt.awake.render.passes.ContentPaint
import com.awakekt.awake.render.passes.RenderFeature
import com.awakekt.awake.render.passes.RenderFrameContext
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.passes.SharedSkyboxRenderFeature
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.MOON_DISC_COLOR
import com.awakekt.awake.render.renderer.SUN_DISC_COLOR
import com.awakekt.awake.render.renderer.UniformWriter
import com.awakekt.awake.render.texture.TextureAsset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * The sun and moon drawn over the sky behind them, on any sky: a gradient, a cubemap or a flat colour.
 *
 * The sun is where the day cycle's sun is (or the scene light, without a day cycle) and the moon opposite it.
 * A body without a texture is the procedural sky's own disc. It draws before geometry and after
 * the features attached before it, so attach it after the sky it sits over.
 *
 * @param sunTexture The sun's image, drawn on a square the size of its disc; null draws the disc.
 * @param moonTexture The moon's image, as [sunTexture]; the phase cuts it.
 * @param look The moon's phase, read every frame.
 * @param shaders The shader set to draw it with.
 * @param additive Add the bodies to the sky rather than covering it.
 */
fun celestialContentFeature(
    sunTexture: TextureAsset? = null,
    moonTexture: TextureAsset? = null,
    look: CelestialLook = CelestialLook(),
    shaders: ShaderSet = PackShaderSets.Celestial,
    additive: Boolean = false,
): ContentFeatureSource = ContentFeatureSource { backend ->
    ContentFeature(
        name = "celestial",
        spec = shaders.stagesFor(backend).spec(
            vertexFormat = VertexFormat.None,
            variant = if (additive) PipelineVariant.SkyAdditive else PipelineVariant.SkyBlended,
            uniforms = CelestialUniformLayout,
        ),
        textures = mapOf(SUN_BINDING to (sunTexture ?: BLANK), MOON_BINDING to (moonTexture ?: BLANK)),
        paint = ContentPaint.AfterOpaque,
    ) { pipeline, uniforms, _ -> CelestialRenderFeature(pipeline, uniforms, look, sunTexture != null, moonTexture != null) }
}

internal class CelestialRenderFeature(
    private val pipeline: PipelineHandle,
    private val uniforms: UniformBlock,
    private val look: CelestialLook,
    private val sunTextured: Boolean,
    private val moonTextured: Boolean,
) : RenderFeature<RenderFrameContext> {
    override val pass = RenderPassSlot.Scene

    private val shared = SharedSkyboxRenderFeature()
    private val inverseVp = Mat4()
    private val frustumPlanes = FloatArray(SURFACE_FRUSTUM_FLOATS)
    private val sun = Vec3f()
    private val sunRight = Vec3f()
    private val sunUp = Vec3f()
    private val moon = Vec3f()
    private val moonRight = Vec3f()
    private val moonUp = Vec3f()
    private var activeCameraEye = Vec3f()
    private var activeCosAngle = 0f
    private var activePhaseSign = 1f
    private val fillUniforms: UniformWriter.() -> Unit = {
        put(CelestialFields.InverseViewProjection, inverseVp)
        put(CelestialFields.CameraEye, activeCameraEye)
        put(CelestialFields.SunDirection, sun)
        put(CelestialFields.SunRight, sunRight)
        put(CelestialFields.SunUp, sunUp)
        put(CelestialFields.MoonDirection, moon)
        put(CelestialFields.MoonRight, moonRight)
        put(CelestialFields.MoonUp, moonUp)
        put(CelestialFields.SunColor, SUN_DISC_COLOR)
        put(CelestialFields.MoonColor, MOON_DISC_COLOR)
        put(CelestialFields.Visibility, look.sunVisibility, look.moonVisibility, 0f, 0f)
        put(CelestialFields.Params, activeCosAngle, activePhaseSign, if (sunTextured) 1f else 0f, if (moonTextured) 1f else 0f)
    }

    internal var drawnFrames: Long = 0L
        private set
    internal var culledFrames: Long = 0L
        private set

    @Suppress("ReturnCount")
    override fun recordCommands(context: RenderFrameContext): Unit = with(context) {
        if (!environment.showSky) return
        if (look.sunVisibility <= 0f && look.moonVisibility <= 0f) {
            culledFrames += 1L
            return
        }
        if (look.followsDirection) sun.set(look.sunDirection.x, look.sunDirection.y, look.sunDirection.z) else writeSunDirection(sun)
        val length = sqrt(sun.x * sun.x + sun.y * sun.y + sun.z * sun.z)
        if (length < MIN_LENGTH) {
            culledFrames += 1L
            return
        }
        sun.set(sun.x / length, sun.y / length, sun.z / length)
        moon.set(-sun.x, -sun.y, -sun.z)
        if (!anyBodyInFrustum(viewProjection)) {
            culledFrames += 1L
            return
        }
        if (!viewProjection.invertInto(inverseVp)) return
        axes(sun, sunRight, sunUp)
        axes(moon, moonRight, moonUp)
        val phase = look.moonPhase.mod(1f)
        val angle = phase * TURN
        activeCameraEye = cameraEye
        activeCosAngle = cos(angle)
        activePhaseSign = if (phase < CelestialLook.FULL_MOON) 1f else -1f
        uniforms.write(frameIndex, fillUniforms)
        shared.recordCommands(recorder, pipeline, uniforms.binding(frameIndex))
        drawnFrames += 1L
    }

    private fun anyBodyInFrustum(vp: Mat4): Boolean {
        if (!isPerspectiveViewProjection(vp) || !extractSurfaceFrustumPlanes(vp, frustumPlanes)) return true
        val sunVisible = look.sunVisibility > 0f && directionInLateralFrustum(frustumPlanes, sun)
        val moonVisible = look.moonVisibility > 0f && directionInLateralFrustum(frustumPlanes, moon)
        return sunVisible || moonVisible
    }

    /** Nothing: the registry owns the pipeline, and the block lives on it. */
    override fun destroy() = Unit
}

/**
 * Tests whether a directional body at infinity along unit vector [dir] (with angular halo margin
 * [CELESTIAL_CULL_SIN]) can intersect the four lateral frustum planes extracted by
 * [extractSurfaceFrustumPlanes].
 */
private fun directionInLateralFrustum(planes: FloatArray, dir: Vec3f): Boolean {
    for (plane in 0 until LATERAL_PLANE_COUNT) {
        val base = plane * FLOATS_PER_FRUSTUM_PLANE
        val a = planes[base]
        val b = planes[base + 1]
        val c = planes[base + 2]
        val lenSq = a * a + b * b + c * c
        if (lenSq > DEGENERATE_DIRECTION_PLANE_SQ) {
            val dot = a * dir.x + b * dir.y + c * dir.z
            if (dot < -CELESTIAL_CULL_SIN * sqrt(lenSq)) return false
        }
    }
    return true
}

/**
 * True when [vp] is a finite perspective projection (non-zero W row), distinguishing real 3D
 * cameras from identity/zero test stubs and orthographic projections.
 */
internal fun isPerspectiveViewProjection(vp: Mat4): Boolean {
    val r3Sq = vp.m30 * vp.m30 + vp.m31 * vp.m31 + vp.m32 * vp.m32
    return r3Sq.isFinite() && r3Sq > PERSPECTIVE_ROW_EPSILON
}

/** Writes the screen-plane axes seen looking along [direction]: right is `direction x up`, up is `right x direction`. */
private fun axes(direction: Vec3f, right: Vec3f, up: Vec3f) {
    // A body at the zenith or nadir has no horizon to take "up" from; use +X there.
    val upX = if (abs(direction.y) < POLE) 0f else 1f
    val upY = if (abs(direction.y) < POLE) 1f else 0f
    right.set(
        -direction.z * upY,
        direction.z * upX,
        direction.x * upY - direction.y * upX,
    )
    val length = sqrt(right.x * right.x + right.y * right.y + right.z * right.z)
    right.set(right.x / length, right.y / length, right.z / length)
    up.set(
        right.y * direction.z - right.z * direction.y,
        right.z * direction.x - right.x * direction.z,
        right.x * direction.y - right.y * direction.x,
    )
}

/** Where [CelestialShader] declares the sun's and moon's textures. */
private const val SUN_BINDING = 1
private const val MOON_BINDING = 2
private const val MIN_LENGTH = 1e-4f
private const val POLE = 0.99f
private const val TURN = (2.0 * PI).toFloat()
private const val LATERAL_PLANE_COUNT = 4
private const val FLOATS_PER_FRUSTUM_PLANE = 4
private const val DEGENERATE_DIRECTION_PLANE_SQ = 1e-12f
private const val CELESTIAL_CULL_SIN = 0.25f
private const val PERSPECTIVE_ROW_EPSILON = 1e-6f

/** A white texel for a body with no texture; the shader ignores it and draws the disc. */
private val BLANK = TextureAsset(ByteArray(4) { 0xFF.toByte() }, 1, 1)
