/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.invertInto
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.renderer.MOON_DISC_COLOR
import com.awakekt.awake.render.renderer.RenderPassKind
import com.awakekt.awake.render.renderer.SUN_DISC_COLOR
import com.awakekt.awake.render.renderer.SkyboxFields
import com.awakekt.awake.render.texture.TextureUploadRecorder

/**
 * The three shared-pass features, written once for every backend.
 *
 * Each pairs a `Shared*RenderFeature` body with a small port a backend implements -- the same
 * split [com.awakekt.awake.render.command.CommandRecorder] already uses, extended to
 * cover the *wiring* around a body and not just the draw calls inside it. Without this the two
 * backends each carried their own near-identical feature class, differing only in whether a
 * resource is frame-indexed.
 *
 * Every port method takes `frameIndex` even though only Vulkan uses it: its GPU resources are
 * per-frame-in-flight and WebGPU's are single-buffered. A backend that does not need it ignores
 * the parameter, which is honest about the difference rather than pushing it back into two
 * copies of the caller.
 *
 * The shadow pass is deliberately absent -- it owns its own render pass on both backends, so it
 * stays each backend's own class with its own signature.
 */

/**
 * The backend half of [OpaqueRenderFeature]: the debug-line pipeline and its staged geometry.
 *
 * @param C The backend's frame-context type -- the staged line mesh is reached through that,
 * since it is per-frame state a `Renderer` owns rather than something this pass can hold.
 */
interface LinePass<in C : RenderFrameContext> {
    /** Writes the model-view-projection matrix for debug lines into uniform storage for [frameIndex]. */
    fun writeMvp(frameIndex: Int, mvp: FloatArray)

    /** This frame's staged lines, or `null` when none were staged. A zero-vertex draw is skipped
     * by [SharedOpaqueRenderFeature] anyway, so returning one is equally valid. */
    fun lineDraw(context: C): PreparedDraw?

    /** Releases any resources allocated for debug line rendering. */
    fun destroy()
}

/**
 * The procedural sky, drawn FIRST in the scene pass with depth test and write both off. Register
 * it before [OpaqueRenderFeature] so scene geometry still paints over it.
 *
 * Authored content, not a capability (docs/reference/render-extensibility.md): construct it only
 * when the app opted into a skybox shader set, and even then it draws nothing unless
 * [RenderFrameContext.environment]'s [GpuEnvironmentState.showSky] flag is on.
 */
class SkyboxRenderFeature(
    private val pipeline: PipelineHandle,
    private val uniforms: UniformBlock,
) : RenderFeature<RenderFrameContext> {
    override val pass = RenderPassSlot.Scene

    private val shared = SharedSkyboxRenderFeature()
    private val inverseVp = Mat4()
    private var activeContext: RenderFrameContext? = null
    private val fillUniforms: com.awakekt.awake.render.renderer.UniformWriter.() -> Unit = {
        val ctx = requireNotNull(activeContext)
        val env = ctx.environment
        put(SkyboxFields.InverseViewProjection, inverseVp)
        put(SkyboxFields.CameraEye, ctx.cameraEye)
        put(SkyboxFields.SunDirection, ctx.light.direction)
        put(SkyboxFields.HorizonColor, env.horizonColor)
        put(SkyboxFields.ZenithColor, env.zenithColor)
        put(SkyboxFields.SunColor, if (env.skyBodies) SUN_DISC_COLOR else Color.Black)
        put(SkyboxFields.MoonColor, if (env.skyBodies) MOON_DISC_COLOR else Color.Black)
    }

    override fun recordCommands(context: RenderFrameContext): Unit = with(context) {
        if (!environment.showSky) return
        // False when this frame's viewProjection can't be inverted -- nothing to draw a sky from.
        if (!viewProjection.invertInto(inverseVp)) return
        activeContext = context
        try {
            uniforms.write(frameIndex, fillUniforms)
        } finally {
            activeContext = null
        }
        shared.recordCommands(
            recorder = recorder,
            pipeline = pipeline,
            uniformBinding = uniforms.binding(frameIndex),
        )
    }

    /** Nothing: the registry owns the pipeline it built, and the block lives on it. */
    override fun destroy() = Unit
}

/**
 * The scene pass's geometry: the primary pipeline's draws, then debug lines, then every other
 * resolved pipeline's group -- that order lives in [SharedOpaqueRenderFeature].
 *
 * A capability, not authored content: always present, and draws nothing of its own when a frame
 * has no draw calls and no staged lines.
 *
 * @param C The backend's frame-context type.
 * @param lines The backend's debug-line pipeline and staged geometry.
 * @param beforeTransparent Content features recorded after opaque geometry and before transparent scene draws.
 * @param opaqueGeometry Content features recorded after opaque scene meshes (e.g. terrain) so meshes reject occluded terrain via Early-Z.
 * @param afterOpaque Content features recorded after opaque geometry and terrain (e.g. skybox and celestial bodies with `LESS_EQUAL` depth test).
 */
class OpaqueRenderFeature<C : RenderFrameContext>(
    private val lines: LinePass<C>,
    private val beforeTransparent: List<RenderFeature<C>>,
    private val opaqueGeometry: List<RenderFeature<C>> = emptyList(),
    private val afterOpaque: List<RenderFeature<C>> = emptyList(),
) : RenderFeature<C> {
    internal val preSplitOpaqueFeatures: List<RenderFeature<C>> get() = opaqueGeometry
    internal val preSplitAfterOpaqueFeatures: List<RenderFeature<C>> get() = afterOpaque
    internal val postSplitFeatures: List<RenderFeature<C>> get() = beforeTransparent
    constructor(lines: LinePass<C>) : this(lines, emptyList(), emptyList(), emptyList())

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        lines: LinePass<C>,
        beforeTransparent: List<RenderFeature<C>>,
    ) : this(lines, beforeTransparent, emptyList(), emptyList())

    override val pass = RenderPassSlot.Scene

    private val shared = SharedOpaqueRenderFeature()
    private val transparent = SharedTransparentRenderFeature(shared)

    override fun prepareFrame(frameIndex: Int, uploads: TextureUploadRecorder) {
        for (i in opaqueGeometry.indices) opaqueGeometry[i].prepareFrame(frameIndex, uploads)
        for (i in afterOpaque.indices) afterOpaque[i].prepareFrame(frameIndex, uploads)
        for (i in beforeTransparent.indices) beforeTransparent[i].prepareFrame(frameIndex, uploads)
    }

    override fun needsCoveringExemptMask(environment: GpuEnvironmentState): Boolean =
        anyNeedsCoveringExemptMask(opaqueGeometry, environment) ||
            anyNeedsCoveringExemptMask(afterOpaque, environment) ||
            anyNeedsCoveringExemptMask(beforeTransparent, environment)

    override fun needsSceneDepth(environment: GpuEnvironmentState): Boolean =
        needsSceneDepthBeforeSplit(environment) || needsSceneDepthAfterSplit(environment)

    override fun needsSceneDepth(input: GpuPassInput): Boolean =
        anyNeedsSceneDepth(opaqueGeometry, input.environment, input) ||
            anyNeedsSceneDepth(afterOpaque, input.environment, input) ||
            anyNeedsSceneDepth(beforeTransparent, input.environment, input)

    /** Whether any feature drawn before the post-opaque split (`opaqueGeometry` or `afterOpaque`) samples scene depth. */
    fun needsSceneDepthBeforeSplit(environment: GpuEnvironmentState): Boolean =
        anyNeedsSceneDepth(opaqueGeometry, environment) ||
            anyNeedsSceneDepth(afterOpaque, environment)

    /** Whether any feature drawn after the post-opaque split (`beforeTransparent`) samples scene depth. */
    fun needsSceneDepthAfterSplit(environment: GpuEnvironmentState): Boolean =
        anyNeedsSceneDepth(beforeTransparent, environment)

    /** Whether any feature drawn after the post-opaque split (`beforeTransparent`) writes depth. */
    fun writesSceneDepthAfterSplit(environment: GpuEnvironmentState): Boolean =
        anyWritesSceneDepth(beforeTransparent, environment)

    /**
     * Records the depth-writing half of the scene pass: opaque meshes, opaque geometry content
     * features (terrain), wireframe edges, and `afterOpaque` sky/celestials.
     */
    override fun recordOpaquePhase(context: C): Unit = with(context) {
        // Debug lines are already in world space (no per-line model matrix), so their MVP is
        // exactly this frame's viewProjection.
        lines.writeMvp(frameIndex, viewProjection.data)
        stats?.countAs(RenderPassKind.SceneOpaque)
        // Opaque meshes draw first so terrain pixels hidden behind buildings, props, and
        // characters are hardware-rejected by Early-Z before running terrain fragment fetches.
        shared.recordCommands(
            recorder = recorder,
            primaryPipeline = primaryPipeline,
            grouped = groupedDrawCalls,
        )
        for (i in opaqueGeometry.indices) opaqueGeometry[i].recordCommands(this)
        // Over the opaque draws, against the depth they wrote, and before anything blends over them.
        shared.recordEdges(recorder, edgeDrawCalls)
        // Far-plane skyboxes and celestial bodies draw after all opaque geometry with LESS_EQUAL
        // depth testing so Early-Z rejects every sky pixel covered by terrain or meshes.
        for (i in afterOpaque.indices) afterOpaque[i].recordCommands(this)
    }

    /**
     * Records the post-opaque half of the scene pass: `beforeTransparent` surfaces (water, clouds),
     * sorted transparent draws, and debug lines. When main-pass depth is reused for `SceneDepth`,
     * backends execute this phase in a read-only-depth render pass with the main depth bound.
     */
    override fun recordPostOpaquePhase(context: C): Unit = with(context) {
        // World-space blended surfaces (such as water and cloud sheets) paint after opaque geometry
        // and sky, and before transparent scene draws so particles and splashes blend over them.
        for (i in beforeTransparent.indices) beforeTransparent[i].recordCommands(this)
        // After the opaque draws, in the same scene pass: a transparent surface must depth-test
        // against opaque geometry already written, and blend over the colour it left behind.
        // A separate RenderPassSlot would put it after the UI, which paints over the scene.
        stats?.countAs(RenderPassKind.SceneTransparent)
        transparent.recordCommands(transparentDrawCalls, recorder)
        stats?.countAs(RenderPassKind.Other)
        // Last in the scene: debug lines are an overlay over every surface, a skeleton inside its
        // skinned mesh included. Recorded earlier, a later pipeline group painted over them.
        shared.recordLines(recorder, lines.lineDraw(context))
    }

    override fun recordCommands(context: C) {
        recordOpaquePhase(context)
        recordPostOpaquePhase(context)
    }

    override fun destroy() {
        lines.destroy()
        for (i in opaqueGeometry.indices) opaqueGeometry[i].destroy()
        for (i in afterOpaque.indices) afterOpaque[i].destroy()
        for (i in beforeTransparent.indices) beforeTransparent[i].destroy()
    }
}

private fun <C : RenderFrameContext> anyNeedsCoveringExemptMask(
    features: List<RenderFeature<C>>,
    environment: GpuEnvironmentState,
): Boolean {
    for (i in features.indices) {
        if (features[i].needsCoveringExemptMask(environment)) return true
    }
    return false
}

private fun <C : RenderFrameContext> anyNeedsSceneDepth(
    features: List<RenderFeature<C>>,
    environment: GpuEnvironmentState,
    input: GpuPassInput? = null,
): Boolean {
    for (i in features.indices) {
        val needed = if (input != null) {
            features[i].needsSceneDepth(input)
        } else {
            features[i].needsSceneDepth(environment)
        }
        if (needed) return true
    }
    return false
}

private fun <C : RenderFrameContext> anyWritesSceneDepth(
    features: List<RenderFeature<C>>,
    environment: GpuEnvironmentState,
): Boolean {
    for (i in features.indices) {
        if (features[i].writesSceneDepth(environment)) return true
    }
    return false
}

/**
 * Whether [features]'s scene pass can split after opaque geometry to sample the main depth
 * attachment directly as `SceneDepth`, skipping the duplicate camera-space depth pre-pass.
 *
 * True when an [OpaqueRenderFeature] is present, at least one post-split scene feature reads
 * `SceneDepth`, no pre-split scene feature reads `SceneDepth`, and no post-split scene feature
 * writes to depth.
 */
fun <C : RenderFrameContext> canSplitSceneForMainDepthReuse(
    features: List<RenderFeature<C>>,
    environment: GpuEnvironmentState,
): Boolean = canSplitSceneForMainDepthReuse(features, environment, input = null)

/** Camera-aware overload of [canSplitSceneForMainDepthReuse] forwarding [input] to `needsSceneDepth`. */
fun <C : RenderFrameContext> canSplitSceneForMainDepthReuse(
    features: List<RenderFeature<C>>,
    input: GpuPassInput,
): Boolean = canSplitSceneForMainDepthReuse(features, input.environment, input = input)

private fun <C : RenderFrameContext> canSplitSceneForMainDepthReuse(
    features: List<RenderFeature<C>>,
    environment: GpuEnvironmentState,
    input: GpuPassInput?,
): Boolean {
    var state = SPLIT_STATE_INITIAL
    var index = 0
    while (index < features.size && (state and SPLIT_BLOCKED) == 0) {
        val feature = features[index]
        if (feature.pass == RenderPassSlot.Scene) {
            state = updateMainDepthSplitState(state, feature, environment, input)
        }
        index += 1
    }
    return (state and SPLIT_SEEN_OPAQUE) != 0 &&
        (state and SPLIT_POST_NEEDS_DEPTH) != 0 &&
        (state and SPLIT_BLOCKED) == 0
}

private const val SPLIT_STATE_INITIAL = 0
private const val SPLIT_SEEN_OPAQUE = 1
private const val SPLIT_POST_NEEDS_DEPTH = 2
private const val SPLIT_BLOCKED = 4

private fun <C : RenderFrameContext> updateMainDepthSplitState(
    state: Int,
    feature: RenderFeature<C>,
    environment: GpuEnvironmentState,
    input: GpuPassInput?,
): Int = when {
    feature is OpaqueRenderFeature<*> -> {
        var next = state or SPLIT_SEEN_OPAQUE
        val beforeNeeds = anyNeedsSceneDepth(feature.preSplitOpaqueFeatures, environment, input) ||
            anyNeedsSceneDepth(feature.preSplitAfterOpaqueFeatures, environment, input)
        val afterNeeds = anyNeedsSceneDepth(feature.postSplitFeatures, environment, input)
        if (beforeNeeds || feature.writesSceneDepthAfterSplit(environment)) {
            next = next or SPLIT_BLOCKED
        } else if (afterNeeds) {
            next = next or SPLIT_POST_NEEDS_DEPTH
        }
        next
    }
    (state and SPLIT_SEEN_OPAQUE) == 0 -> {
        val needed = if (input != null) feature.needsSceneDepth(input) else feature.needsSceneDepth(environment)
        if (needed) state or SPLIT_BLOCKED else state
    }
    feature.writesSceneDepth(environment) -> state or SPLIT_BLOCKED
    (if (input != null) feature.needsSceneDepth(input) else feature.needsSceneDepth(environment)) ->
        state or SPLIT_POST_NEEDS_DEPTH
    else -> state
}

/**
 * Records all scene features up to and including [OpaqueRenderFeature.recordOpaquePhase], ending
 * right after opaque geometry, edges, and `afterOpaque` sky/celestials so the main depth buffer is
 * complete and ready to transition to read-only.
 */
fun <C : RenderFrameContext> recordSceneOpaquePhase(
    features: List<RenderFeature<C>>,
    context: C,
) {
    context.stats?.countAs(RenderPassKind.Other)
    var done = false
    var index = 0
    while (index < features.size && !done) {
        val feature = features[index]
        if (feature.pass == RenderPassSlot.Scene) {
            feature.recordOpaquePhase(context)
            done = feature is OpaqueRenderFeature<*>
        }
        index += 1
    }
    context.stats?.countAs(RenderPassKind.Other)
}

/**
 * Records [OpaqueRenderFeature.recordPostOpaquePhase] followed by every scene feature registered
 * after it (`AfterGeometry` fog, sun flare, outlines) against the main pass's read-only depth.
 */
fun <C : RenderFrameContext> recordScenePostOpaquePhase(
    features: List<RenderFeature<C>>,
    context: C,
) {
    context.stats?.countAs(RenderPassKind.Other)
    var afterOpaque = false
    for (index in features.indices) {
        val feature = features[index]
        if (feature.pass != RenderPassSlot.Scene) continue
        if (feature is OpaqueRenderFeature<*>) {
            feature.recordPostOpaquePhase(context)
            afterOpaque = true
        } else if (afterOpaque) {
            feature.recordPostOpaquePhase(context)
        }
    }
    context.stats?.countAs(RenderPassKind.Other)
}
