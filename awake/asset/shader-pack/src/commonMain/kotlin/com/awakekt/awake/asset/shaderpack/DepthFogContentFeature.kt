/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.shaders.ContentFeatureSource
import com.awakekt.awake.asset.shaders.aslShaderSet
import com.awakekt.awake.asset.shaders.spec
import com.awakekt.awake.asset.shaders.stagesFor
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.invertInto
import com.awakekt.awake.render.command.COVERING_EXEMPT_MASK_LAYER
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.passes.ContentFeature
import com.awakekt.awake.render.passes.ContentPaint
import com.awakekt.awake.render.passes.RenderFeature
import com.awakekt.awake.render.passes.RenderFrameContext
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.DepthFogFields
import com.awakekt.awake.render.renderer.DepthFogUniformLayout
import com.awakekt.awake.render.renderer.UniformWriter

/** A full-screen triangle covers the viewport in three vertices; see `fullScreenTriangleCorner`. */
private const val FULLSCREEN_TRIANGLE_VERTICES = 3

/**
 * Distance fog over the whole frame, as a feature an app opts into.
 *
 * Requires `RenderPlan.sceneDepthShaderSet`: this reads the camera-space depth that pass writes,
 * and a plan that omits it leaves this feature blending nothing (the depth group is an empty
 * layout, and the backend narrows the pass away with a report). The pair is the point -- fog is
 * the cheapest thing that actually consumes scene depth, and water and soft particles read the
 * same group the same way.
 *
 * Drawn [ContentPaint.AfterGeometry], unlike [skyboxContentFeature]: the sky is a backdrop and
 * this covers what has already been painted.
 *
 * The shader is emitted per backend rather than shared, because sampling a rendered depth target
 * by screen position is the one place the two clip-space conventions differ -- see
 * [ndcToUv], which decides it from the clip space rather than from a flag someone remembered.
 *
 * @param color Fog colour. Its alpha is the density per world unit, packed the way `lit_shadow`'s
 * own `fogColor` is, so the two fogs are tuned in the same units.
 * @param isVisible Read every frame, so a consumer can toggle fog without rebuilding the plan.
 */
fun depthFogContentFeature(
    color: Color,
    isVisible: () -> Boolean = { true },
): ContentFeatureSource = ContentFeatureSource { backend ->
    val shaders = aslShaderSet { clipSpace -> depthFogShader(clipSpace, exempting = true) }
    val stages = shaders.stagesFor(backend)
    ContentFeature(
        name = "depth_fog",
        spec = stages.spec(
            vertexFormat = VertexFormat.None,
            variant = PipelineVariant.Overlay,
            uniforms = DepthFogUniformLayout,
        ),
        paint = ContentPaint.AfterGeometry,
        samplesSceneDepth = true,
        // Unlit draws mark their pixels in the mask, and the fog leaves those as they drew.
        samplesMask = true,
    ) { pipeline, uniforms, _ -> DepthFogRenderFeature(pipeline, uniforms, color, isVisible) }
}

/**
 * Records the fog's full-screen triangle, having written this frame's camera.
 *
 * Public for the same reason [TerrainRenderFeature] is: a test that builds the pipeline itself
 * drives the real recording path rather than restating it.
 */
class DepthFogRenderFeature(
    private val pipeline: PipelineHandle,
    private val uniforms: UniformBlock,
    private val color: Color,
    private val isVisible: () -> Boolean = { true },
) : RenderFeature<RenderFrameContext> {
    override val pass = RenderPassSlot.Scene

    private val inverseVp = Mat4()
    private var activeContext: RenderFrameContext? = null
    private var activeExemptFlag = 0f
    private val fillUniforms: UniformWriter.() -> Unit = {
        val ctx = requireNotNull(activeContext)
        put(DepthFogFields.InverseViewProjection, inverseVp)
        put(DepthFogFields.CameraEye, ctx.cameraEye, activeExemptFlag)
        put(DepthFogFields.FogColor, color)
    }

    override fun needsCoveringExemptMask(environment: GpuEnvironmentState): Boolean =
        color.a > 0f && isVisible() && environment.debugView == GpuDebugView.Off

    override fun needsSceneDepth(environment: GpuEnvironmentState): Boolean =
        color.a > 0f && isVisible() && environment.debugView == GpuDebugView.Off

    override fun recordCommands(context: RenderFrameContext) {
        // A debug view's colours are data; fog over them would misreport it.
        if (color.a <= 0f || !isVisible() || context.environment.debugView != GpuDebugView.Off) return
        // False when this frame's viewProjection is singular -- no world position to unproject a
        // fog distance from, the same guard the sky makes for the same reason.
        if (!context.viewProjection.invertInto(inverseVp)) return
        // The exempt layer holds this frame's depth only when this frame drew into it.
        val masks = context.passInput?.maskPasses
        var exemptDrawn = false
        if (masks != null) {
            for (i in masks.indices) {
                if (masks[i].targetLayer == COVERING_EXEMPT_MASK_LAYER) {
                    exemptDrawn = true
                    break
                }
            }
        }
        activeExemptFlag = if (exemptDrawn) 1f else 0f
        activeContext = context
        try {
            uniforms.write(context.frameIndex, fillUniforms)
        } finally {
            activeContext = null
        }
        val recorder: CommandRecorder = context.recorder
        recorder.bindPipeline(pipeline)
        recorder.bindMaterial(BindingSemantic.Material, uniforms.binding(context.frameIndex))
        // Null on Vulkan, which binds its scene-depth set with the pipeline -- see
        // RenderFrameContext.sceneDepthBinding.
        context.sceneDepthBinding(pipeline)?.let {
            recorder.bindMaterial(BindingSemantic.SceneDepth, it)
        }
        // Null on Vulkan, which binds the mask with the pipeline, as it does scene depth.
        context.engineBinding(pipeline, BindingSemantic.MaskDepth)?.let {
            recorder.bindMaterial(BindingSemantic.MaskDepth, it)
        }
        recorder.draw(FULLSCREEN_TRIANGLE_VERTICES, 1)
    }

    /** Nothing: the registry owns the pipeline it built, and the block lives on it. */
    override fun destroy() = Unit
}
