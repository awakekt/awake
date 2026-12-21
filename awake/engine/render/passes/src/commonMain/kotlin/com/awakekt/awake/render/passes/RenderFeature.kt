/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.GpuShadowCascadeData
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.passes.uniforms.DEFAULT_SCENE_LIGHT
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.EffectQuality
import com.awakekt.awake.render.renderer.RenderPassKind
import com.awakekt.awake.render.renderer.RenderStatsCounter
import com.awakekt.awake.render.texture.TextureUploadRecorder

/**
 * Which of the two render passes a feature's commands are valid inside. Not a feature
 * *hierarchy*: both slots share one [RenderFeature] interface, this only says which pass a
 * backend must have begun before calling it.
 *
 * The shadow pass is absent on purpose -- it owns its own render pass and is not a
 * [RenderFeature] at all. Add a third slot only when a second standalone-pass feature actually
 * exists, not on spec.
 */
enum class RenderPassSlot {
    /** The 3D scene rendering pass. */
    Scene,

    /** The 2D user interface rendering pass. */
    Ui,
}

/**
 * Everything a [RenderFeature] may see of the frame being recorded -- deliberately narrow, and
 * carrying no `Renderer` behavior: nothing here can drive a frame, only read what one already
 * staged.
 *
 * This is the backend-neutral floor. A backend whose features need more (its own command-buffer
 * handle, lazily built UI pipelines, a pooled mesh allocator) extends this with its own
 * sub-interface and parameterizes [RenderFeature] on it -- see that type's [C].
 */
interface RenderFrameContext {
    /** Monotonically increasing index of the current frame being rendered. */
    val frameIndex: Int

    /** Computed once per frame by whoever builds this context -- every scene feature needs the
     * same grouping, so it is not recomputed per feature. */
    val groupedDrawCalls: Map<out PipelineHandle, List<PreparedDraw>>

    /**
     * This frame's transparent draws, already sorted back-to-front against [cameraEye].
     *
     * A flat list, not grouped by pipeline: grouping exists to batch state changes, and batching
     * reorders. Transparency needs the order preserved, so it trades that batching away. Empty in
     * the common case, which costs one iteration of nothing.
     */
    val transparentDrawCalls: List<PreparedDraw>
        get() = emptyList()

    /** This frame's wireframe overlay: the opaque draws' edges, drawn over them. Empty with no wireframe. */
    val edgeDrawCalls: List<PreparedDraw>
        get() = passInput?.resolvedEdgeDraws.orEmpty()

    /** Primary pipeline handle associated with this frame's pass. */
    val primaryPipeline: PipelineHandle

    /** This frame's camera matrices and light direction for features that write their own pipeline's
     * uniform block (debug lines, sky) before drawing with it. */
    val viewProjection: Mat4

    /** Position of the camera eye in world space. */
    val cameraEye: Vec3f

    /** The dominant scene light parameters for this frame. */
    val light: SceneLight get() = DEFAULT_SCENE_LIGHT

    /** Normalized direction pointing towards the sun / directional light source. */
    val sunDirection: Vec3f get() = light.direction

    /**
     * Writes the direction toward the pass's sun into [out], the scene's light when the frame
     * came from the scene compiler, else [sunDirection]. Allocates nothing, so a feature calls it each frame.
     */
    fun writeSunDirection(out: Vec3f) {
        if (passInput?.writeSunDirection(out) == true) return
        val fallback = sunDirection
        out.set(fallback.x, fallback.y, fallback.z)
    }

    /** The canonical lowered environment policy for this pass. It contains no ECS or authoring
     * types; scene code creates it before the packet reaches a backend. */
    val environment: GpuEnvironmentState get() = GpuEnvironmentState.Default

    /** The surface width this pass draws into, for scissor clamping. */
    val surfaceWidth: Int

    /** The surface height this pass draws into, for scissor clamping. */
    val surfaceHeight: Int

    /** Already aimed at this frame's pass -- a feature records through this rather than issuing
     * graphics calls itself, which is what lets a feature body be shared across backends. */
    val recorder: CommandRecorder

    /** The backend's draw counter, which features tag by pass; null for a backend that does not count. */
    val stats: RenderStatsCounter? get() = null

    /**
     * Active effect quality tier for this frame. Multi-pass and heavy overlay features (such as
     * soft silhouette outlines) scale down on [EffectQuality.Low] and skip on [EffectQuality.Off].
     */
    val effectQuality: EffectQuality get() = EffectQuality.High

    /**
     * This frame's camera-space depth group for [pipeline], or null when there is nothing to
     * bind -- the app opted into no scene-depth pass, or the backend binds it without being asked.
     *
     * Per pipeline because a WebGPU bind group is built against one pipeline's layout; Vulkan
     * returns null and binds its own set when the pipeline is bound, exactly as
     * [PreparedDraw.sceneDepthBinding] is null there. A feature calls this and binds whatever
     * comes back, which is correct on both.
     */
    fun sceneDepthBinding(pipeline: PipelineHandle): MaterialBinding? = null

    /**
     * The pass this frame records, when it came from the scene compiler; null on the direct draw
     * paths. What a feature needs from the scene's lighting (cascades, camera forward, the packed
     * scene light) is read from here.
     */
    val passInput: GpuPassInput? get() = null

    /** This frame's shadow cascades, or null when no shadow pass renders. */
    val shadowCascades: GpuShadowCascadeData? get() = passInput?.shadowCascadeData

    /**
     * This frame's engine-owned group [semantic] (the shadow map, say) for [pipeline], when its
     * shader declares it. Same contract as [sceneDepthBinding]: WebGPU builds a bind group per
     * pipeline, Vulkan returns null and binds its own set when the pipeline is bound. With no shadow
     * pass the engine binds a placeholder shadow map, so a shader that declares that group still
     * draws; it just has no cascades to read.
     */
    fun engineBinding(pipeline: PipelineHandle, semantic: BindingSemantic): MaterialBinding? = null
}

/**
 * One unit of drawing inside a render pass someone else begins and ends. Registration order in a
 * backend's feature list is paint order within a slot.
 *
 * [C] is contravariant so a feature written against the neutral [RenderFrameContext] alone
 * slots into any backend's list, while a feature needing backend specifics declares that
 * backend's own context type and only fits there.
 */
interface RenderFeature<in C : RenderFrameContext> {
    /** Which render pass slot this feature belongs to. */
    val pass: RenderPassSlot

    /** Prepares writable frame resources before any depth, scene or UI pass records. */
    fun prepareFrame(frameIndex: Int, uploads: TextureUploadRecorder) = Unit

    /**
     * Whether this feature reads [com.awakekt.awake.render.command.COVERING_EXEMPT_MASK_LAYER]
     * during [environment]'s frame. Backends omit that mask layer when no attached feature needs
     * it, avoiding a full-scene depth re-render of unlit draws on frames without covering effects.
     */
    fun needsCoveringExemptMask(environment: GpuEnvironmentState): Boolean = false

    /**
     * Whether this feature reads [com.awakekt.awake.render.pipeline.BindingSemantic.SceneDepth]
     * during [environment]'s frame. Backends skip the camera-space scene-depth pre-pass and keep
     * its target dormant when no attached feature or scene pipeline needs scene depth.
     */
    fun needsSceneDepth(environment: GpuEnvironmentState): Boolean = false

    /**
     * Camera-aware overload of [needsSceneDepth] receiving this frame's full [input] (`viewProjection`,
     * `cameraEye`, and `environment`) so spatially bounded features (such as water surfaces) skip the
     * scene-depth pass when off-screen or beyond depth-sampling LOD distance.
     */
    fun needsSceneDepth(input: GpuPassInput): Boolean = needsSceneDepth(input.environment)

    /**
     * Whether this feature writes to the scene depth attachment during [environment]'s frame.
     * Post-opaque features must leave depth read-only so backends can sample the main pass's depth
     * directly without a separate camera-space depth pre-pass.
     */
    fun writesSceneDepth(environment: GpuEnvironmentState): Boolean = false

    /**
     * Records this feature's opaque (depth-writing) phase when a backend splits the scene pass to
     * sample main-pass depth directly. Defaults to [recordCommands] for non-splitting features.
     */
    fun recordOpaquePhase(context: C) = recordCommands(context)

    /**
     * Records this feature's post-opaque (read-only depth) phase when a backend splits the scene
     * pass to sample main-pass depth directly. Defaults to [recordCommands] for non-splitting features.
     */
    fun recordPostOpaquePhase(context: C) = recordCommands(context)

    /** Records drawing commands for this feature into the command buffer using [context]. */
    fun recordCommands(context: C)

    /** Destroys any backend resources owned by this feature. */
    fun destroy()
}

/** Ordered preparation, called after the frame-slot fence and before opening render passes. */
fun prepareFrameResources(features: List<RenderFeature<*>>, frameIndex: Int, uploads: TextureUploadRecorder) {
    for (index in features.indices) features[index].prepareFrame(frameIndex, uploads)
}

/**
 * Records every feature registered for [slot], in order, into a pass the caller has begun.
 *
 * @param C The backend's frame-context type.
 * @param features The backend's ordered feature list.
 * @param slot Which pass is currently open.
 * @param context This frame's context.
 */
fun <C : RenderFrameContext> recordPassFeatures(
    features: List<RenderFeature<C>>,
    slot: RenderPassSlot,
    context: C,
) {
    context.stats?.countAs(if (slot == RenderPassSlot.Ui) RenderPassKind.Ui else RenderPassKind.Other)
    var index = 0
    while (index < features.size) {
        val feature = features[index]
        if (feature.pass == slot) feature.recordCommands(context)
        index += 1
    }
    context.stats?.countAs(RenderPassKind.Other)
}
