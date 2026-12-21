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
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.passes.ContentFeature
import com.awakekt.awake.render.passes.ContentGeometry
import com.awakekt.awake.render.passes.ContentPaint
import com.awakekt.awake.render.passes.RenderFeature
import com.awakekt.awake.render.passes.RenderFrameContext
import com.awakekt.awake.render.passes.RenderPassSlot
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.pipeline.PipelineVariant
import com.awakekt.awake.render.renderer.UniformWriter

private const val VERTEX_BINDING = 0
private const val DEFAULT_CLOUD_AMBIENT = 0.40f

/**
 * Single-pass procedural cloud layer drawn after opaque geometry on any [VertexFormat.PositionNormalColorUv] mesh.
 *
 * Replaces stacked multi-mesh cloud sheets with a single draw call (halving transparent overdraw), uses zero
 * textures, and switches between [CloudLayerQuality.Fast] and [CloudLayerQuality.Standard] uniformly via [look].
 */
fun cloudLayerContentFeature(
    geometry: MeshGeometry,
    look: CloudLayerLook = CloudLayerLook(),
    name: String = "cloud_layer",
    shaders: ShaderSet = PackShaderSets.CloudLayer,
): ContentFeatureSource = ContentFeatureSource { backend ->
    val partitioned = SpatialSurfaceChunks.partition(geometry, DEFAULT_CLOUD_CHUNK_SIZE)
    val localBounds = partitioned.geometry.bounds
    val fastSpec = shaders.solidOpaque?.stagesFor(backend)?.spec(
        vertexFormat = VertexFormat.PositionNormalColorUv,
        variant = PipelineVariant.AlphaBlended,
        uniforms = CloudLayerUniformLayout,
    )
    ContentFeature(
        name = name,
        spec = shaders.stagesFor(backend).spec(
            vertexFormat = VertexFormat.PositionNormalColorUv,
            variant = PipelineVariant.AlphaBlended,
            uniforms = CloudLayerUniformLayout,
        ),
        geometry = partitioned.geometry,
        paint = ContentPaint.BeforeTransparent,
        images = emptyMap(),
        alternateSpec = fastSpec,
        buildWithAlternate = { pipeline, fastPipeline, uniforms, uploaded ->
            CloudLayerRenderFeature.create(
                pipeline = pipeline,
                uniforms = uniforms,
                geometry = requireNotNull(uploaded) { "Cloud layer declares geometry, so the engine must have uploaded it." },
                look = look,
                fastPipeline = fastPipeline,
                bounds = localBounds,
                chunks = partitioned.chunks,
            )
        },
    ) { pipeline, uniforms, uploaded ->
        CloudLayerRenderFeature.create(
            pipeline = pipeline,
            uniforms = uniforms,
            geometry = requireNotNull(uploaded) { "Cloud layer declares geometry, so the engine must have uploaded it." },
            look = look,
            fastPipeline = null,
            bounds = localBounds,
            chunks = partitioned.chunks,
        )
    }
}

/** Records a single-pass procedural cloud layer over uploaded [ContentGeometry]. */
class CloudLayerRenderFeature private constructor(
    private val pipeline: PipelineHandle,
    private val uniforms: UniformBlock,
    private val geometry: ContentGeometry,
    private val look: CloudLayerLook,
    private val fastPipeline: PipelineHandle?,
    bounds: Aabb?,
    private val chunks: SpatialSurfaceChunks?,
) : RenderFeature<RenderFrameContext> {
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: CloudLayerLook,
        fastPipeline: PipelineHandle? = null,
        bounds: Aabb? = null,
    ) : this(pipeline, uniforms, geometry, look, fastPipeline, bounds, chunks = null)

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: CloudLayerLook,
    ) : this(pipeline, uniforms, geometry, look, fastPipeline = null, bounds = null, chunks = null)

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: CloudLayerLook,
        fastPipeline: PipelineHandle? = null,
    ) : this(pipeline, uniforms, geometry, look, fastPipeline, bounds = null, chunks = null)

    override val pass = RenderPassSlot.Scene

    private val culler = SurfaceBoundsCuller(bounds)
    private val frustumPlanes = FloatArray(SURFACE_FRUSTUM_FLOATS)
    private val chunkStates = ByteArray(chunks?.chunkCount ?: 0)
    private val sun = Vec3f()
    internal var drawnFrames: Long = 0L
        private set
    internal var culledFrames: Long = 0L
        private set
    internal var drawnChunks: Long = 0L
        private set
    internal var culledChunks: Long = 0L
        private set
    private var activeContext: RenderFrameContext? = null
    private var activeLightR = 0f
    private var activeLightG = 0f
    private var activeLightB = 0f
    private var activeAmbient = DEFAULT_CLOUD_AMBIENT
    private val fillUniforms: UniformWriter.() -> Unit = {
        val ctx = requireNotNull(activeContext)
        val env = ctx.environment
        put(CloudLayerFields.ViewProjection, ctx.viewProjection)
        put(CloudLayerFields.CameraEye, ctx.cameraEye, look.timeSeconds)
        put(CloudLayerFields.LightDirection, sun, look.quality.code.toFloat())
        put(CloudLayerFields.LightColor, activeLightR, activeLightG, activeLightB, activeAmbient)
        put(CloudLayerFields.HorizonColor, env.horizonColor.r, env.horizonColor.g, env.horizonColor.b, env.exposure)
        put(CloudLayerFields.FogColor, env.fogColor.r, env.fogColor.g, env.fogColor.b, env.fogDensity)
        put(CloudLayerFields.FogAndFade, env.fogStart, env.fogEnd, look.fadeStart, look.fadeEnd)
        put(CloudLayerFields.CloudColor, look.cloudColor.r, look.cloudColor.g, look.cloudColor.b, look.scale)
        put(CloudLayerFields.ShadowColor, look.shadowColor.r, look.shadowColor.g, look.shadowColor.b, look.opacity)
        put(CloudLayerFields.CloudParams, look.driftSpeedX, look.driftSpeedZ, look.coverage, look.softness)
        put(CloudLayerFields.Origin, look.origin, 0f)
    }

    override fun recordCommands(context: RenderFrameContext): Unit = with(context) {
        if (!look.enabled || environment.debugView != GpuDebugView.Off) return
        val maxDist = effectiveMaxDistance()
        val surfaceChunks = chunks
        if (surfaceChunks != null && geometry.indexBuffer != null && geometry.elementCount == surfaceChunks.totalIndexCount) {
            recordChunked(context, surfaceChunks, maxDist)
            return
        }
        if (!culler.isVisible(viewProjection, look.origin, cameraEye, maxDist)) {
            culledFrames += 1L
            return
        }
        writeCloudUniforms(context)
        val activePipeline = if (look.quality == CloudLayerQuality.Fast && fastPipeline != null) fastPipeline else pipeline
        recorder.bindPipeline(activePipeline)
        recorder.bindMaterial(BindingSemantic.Material, uniforms.binding(frameIndex))
        recorder.bindVertexBuffer(VERTEX_BINDING, geometry.vertexBuffer)
        val indices = geometry.indexBuffer
        if (indices != null) {
            recorder.bindIndexBuffer(indices)
            recorder.drawIndexed(geometry.elementCount)
        } else {
            recorder.draw(geometry.elementCount, 1)
        }
        drawnFrames += 1L
    }

    private fun recordChunked(
        context: RenderFrameContext,
        surfaceChunks: SpatialSurfaceChunks,
        maxDist: Float,
    ): Unit = with(context) {
        val visibleCount = surfaceChunks.classifyVisible(
            viewProjection = viewProjection,
            origin = look.origin,
            eye = cameraEye,
            maxDistance = maxDist,
            fastLodDistance = 0f,
            forceFast = false,
            planes = frustumPlanes,
            outStates = chunkStates,
        )
        culledChunks += (surfaceChunks.chunkCount - visibleCount).toLong()
        if (visibleCount == 0) {
            culledFrames += 1L
            return
        }
        drawnChunks += visibleCount.toLong()
        writeCloudUniforms(context)
        val activePipeline = if (look.quality == CloudLayerQuality.Fast && fastPipeline != null) fastPipeline else pipeline
        recorder.bindPipeline(activePipeline)
        recorder.bindMaterial(BindingSemantic.Material, uniforms.binding(frameIndex))
        recorder.bindVertexBuffer(VERTEX_BINDING, geometry.vertexBuffer)
        recorder.bindIndexBuffer(requireNotNull(geometry.indexBuffer))
        var runStart = -1
        var runCount = 0
        for (i in 0 until surfaceChunks.chunkCount) {
            if (chunkStates[i] == CHUNK_CULLED) continue
            val first = surfaceChunks.firstIndices[i]
            val count = surfaceChunks.indexCounts[i]
            if (runCount == 0) {
                runStart = first
                runCount = count
            } else if (runStart + runCount == first) {
                runCount += count
            } else {
                recorder.drawIndexed(runCount, 1, runStart)
                runStart = first
                runCount = count
            }
        }
        if (runCount > 0) recorder.drawIndexed(runCount, 1, runStart)
        drawnFrames += 1L
    }

    private fun effectiveMaxDistance(): Float =
        if (look.fadeEnd > look.fadeStart && look.fadeEnd > 0f) look.fadeEnd else 0f

    private fun writeCloudUniforms(context: RenderFrameContext) = with(context) {
        writeSunDirection(sun)
        val lightOverride = look.lightColorOverride
        activeLightR = lightOverride?.r ?: light.color.x
        activeLightG = lightOverride?.g ?: light.color.y
        activeLightB = lightOverride?.b ?: light.color.z
        activeAmbient = look.ambientOverride ?: light.ambient ?: DEFAULT_CLOUD_AMBIENT
        activeContext = context
        try {
            uniforms.write(frameIndex, fillUniforms)
        } finally {
            activeContext = null
        }
    }

    override fun destroy() = Unit

    internal companion object {
        @Suppress("LongParameterList")
        fun create(
            pipeline: PipelineHandle,
            uniforms: UniformBlock,
            geometry: ContentGeometry,
            look: CloudLayerLook,
            fastPipeline: PipelineHandle?,
            bounds: Aabb?,
            chunks: SpatialSurfaceChunks?,
        ): CloudLayerRenderFeature = CloudLayerRenderFeature(
            pipeline,
            uniforms,
            geometry,
            look,
            fastPipeline,
            bounds,
            chunks,
        )
    }
}
