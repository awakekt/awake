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
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.invertInto
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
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
private const val DEFAULT_WATER_AMBIENT = 0.35f
private val IDENTITY_MATRIX = Mat4()

/**
 * Procedural stylized water drawn after opaque geometry on any [VertexFormat.PositionNormalColorUv] mesh.
 *
 * Switches between [StylizedWaterQuality.Fast] and [StylizedWaterQuality.Standard] uniformly via [look]
 * with zero pipeline rebuilds, culls surfaces outside the camera frustum or beyond effective draw
 * distance using precomputed mesh bounds, and automatically drops distant surfaces beyond
 * [StylizedWaterLook.fastLodDistance] to the zero-texture `Fast` pipeline. When [samplesDepth] is true
 * (and the render plan provides `sceneDepthShaderSet`), the [StylizedWaterQuality.Standard] tier draws
 * animated contact foam and bubble rings around shorelines, rocks, pillars, and wading characters while
 * [StylizedWaterQuality.Fast] keeps zero texture fetches.
 */
fun stylizedWaterContentFeature(
    geometry: MeshGeometry,
    look: StylizedWaterLook = StylizedWaterLook(),
    name: String = "stylized_water",
    samplesDepth: Boolean = false,
    shaders: ShaderSet = if (samplesDepth) PackShaderSets.StylizedWaterDepth else PackShaderSets.StylizedWater,
): ContentFeatureSource = ContentFeatureSource { backend ->
    val partitioned = SpatialSurfaceChunks.partition(geometry, DEFAULT_WATER_CHUNK_SIZE)
    val localBounds = partitioned.geometry.bounds
    val fastSpec = shaders.solidOpaque?.stagesFor(backend)?.spec(
        vertexFormat = VertexFormat.PositionNormalColorUv,
        variant = PipelineVariant.AlphaBlended,
        uniforms = StylizedWaterUniformLayout,
    )
    ContentFeature(
        name = name,
        spec = shaders.stagesFor(backend).spec(
            vertexFormat = VertexFormat.PositionNormalColorUv,
            variant = PipelineVariant.AlphaBlended,
            uniforms = StylizedWaterUniformLayout,
        ),
        geometry = partitioned.geometry,
        paint = ContentPaint.BeforeTransparent,
        samplesSceneDepth = samplesDepth,
        images = emptyMap(),
        alternateSpec = fastSpec,
        buildWithAlternate = { pipeline, fastPipeline, uniforms, uploaded ->
            StylizedWaterRenderFeature.create(
                pipeline = pipeline,
                uniforms = uniforms,
                geometry = requireNotNull(uploaded) { "Stylized water declares geometry, so the engine must have uploaded it." },
                look = look,
                samplesDepth = samplesDepth,
                fastPipeline = fastPipeline,
                bounds = localBounds,
                chunks = partitioned.chunks,
            )
        },
    ) { pipeline, uniforms, uploaded ->
        StylizedWaterRenderFeature.create(
            pipeline = pipeline,
            uniforms = uniforms,
            geometry = requireNotNull(uploaded) { "Stylized water declares geometry, so the engine must have uploaded it." },
            look = look,
            samplesDepth = samplesDepth,
            fastPipeline = null,
            bounds = localBounds,
            chunks = partitioned.chunks,
        )
    }
}

/** Records a stylized water surface pass over uploaded [ContentGeometry]. */
class StylizedWaterRenderFeature private constructor(
    private val pipeline: PipelineHandle,
    private val uniforms: UniformBlock,
    private val geometry: ContentGeometry,
    private val look: StylizedWaterLook,
    private val samplesDepth: Boolean,
    private val fastPipeline: PipelineHandle?,
    bounds: Aabb?,
    private val chunks: SpatialSurfaceChunks?,
) : RenderFeature<RenderFrameContext> {
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: StylizedWaterLook,
        samplesDepth: Boolean = false,
        fastPipeline: PipelineHandle? = null,
        bounds: Aabb? = null,
    ) : this(pipeline, uniforms, geometry, look, samplesDepth, fastPipeline, bounds, chunks = null)

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: StylizedWaterLook,
        samplesDepth: Boolean = false,
    ) : this(pipeline, uniforms, geometry, look, samplesDepth, fastPipeline = null, bounds = null, chunks = null)

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        pipeline: PipelineHandle,
        uniforms: UniformBlock,
        geometry: ContentGeometry,
        look: StylizedWaterLook,
        samplesDepth: Boolean = false,
        fastPipeline: PipelineHandle? = null,
    ) : this(pipeline, uniforms, geometry, look, samplesDepth, fastPipeline, bounds = null, chunks = null)

    override val pass = RenderPassSlot.Scene

    private val culler = SurfaceBoundsCuller(bounds)
    private val frustumPlanes = FloatArray(SURFACE_FRUSTUM_FLOATS)
    private val chunkStates = ByteArray(chunks?.chunkCount ?: 0)
    private val inverseVp = Mat4()
    private val sun = Vec3f()
    private var activeContext: RenderFrameContext? = null
    private var activeLightR = 0f
    private var activeLightG = 0f
    private var activeLightB = 0f
    private var activeAmbient = DEFAULT_WATER_AMBIENT
    private var activeInverseVp: Mat4 = IDENTITY_MATRIX
    private var activeMaxDrawDistance = 0f

    internal var drawnFrames: Long = 0L
        private set
    internal var culledFrames: Long = 0L
        private set
    internal var fastLodFrames: Long = 0L
        private set
    internal var drawnChunks: Long = 0L
        private set
    internal var culledChunks: Long = 0L
        private set
    internal var fastLodChunks: Long = 0L
        private set

    private val fillUniforms: UniformWriter.() -> Unit = {
        val ctx = requireNotNull(activeContext)
        val env = ctx.environment
        put(StylizedWaterFields.ViewProjection, ctx.viewProjection)
        put(StylizedWaterFields.InverseViewProjection, activeInverseVp)
        put(StylizedWaterFields.CameraEye, ctx.cameraEye, look.timeSeconds)
        put(StylizedWaterFields.LightDirection, sun, look.quality.code.toFloat())
        put(StylizedWaterFields.LightColor, activeLightR, activeLightG, activeLightB, activeAmbient)
        put(StylizedWaterFields.HorizonColor, env.horizonColor.r, env.horizonColor.g, env.horizonColor.b, env.exposure)
        put(StylizedWaterFields.ZenithColor, env.zenithColor.r, env.zenithColor.g, env.zenithColor.b, look.opacity)
        put(StylizedWaterFields.FogColor, env.fogColor.r, env.fogColor.g, env.fogColor.b, env.fogDensity)
        put(StylizedWaterFields.FogRange, env.fogStart, env.fogEnd, look.origin.y, activeMaxDrawDistance)
        put(StylizedWaterFields.ShallowColor, look.shallowColor.r, look.shallowColor.g, look.shallowColor.b, look.waveScale)
        put(StylizedWaterFields.DeepColor, look.deepColor.r, look.deepColor.g, look.deepColor.b, look.waveSpeed)
        put(StylizedWaterFields.FoamColor, look.foamColor.r, look.foamColor.g, look.foamColor.b, look.waveStrength)
        put(StylizedWaterFields.HighlightParams, look.sunGlintStrength, look.crestHighlightStrength, look.origin.x, look.origin.z)
        put(StylizedWaterFields.FlowAndFoam, look.flowDirectionX, look.flowDirectionZ, look.contactFoamWidth, look.contactFoamStrength)
    }

    override fun needsSceneDepth(environment: GpuEnvironmentState): Boolean =
        samplesDepth &&
            look.enabled &&
            environment.debugView == GpuDebugView.Off &&
            !(look.quality == StylizedWaterQuality.Fast && fastPipeline != null)

    override fun needsSceneDepth(input: GpuPassInput): Boolean {
        val env = input.environment
        if (!needsSceneDepth(env)) return false
        val maxDist = effectiveMaxDistance(env)
        val surfaceChunks = chunks
        return if (surfaceChunks != null && geometry.indexBuffer != null && geometry.elementCount == surfaceChunks.totalIndexCount) {
            surfaceChunks.hasVisibleWithin(input.viewProjection, look.origin, input.cameraEye, effectiveDepthLodDistance(maxDist), frustumPlanes)
        } else {
            culler.isVisible(input.viewProjection, look.origin, input.cameraEye, maxDist) && !usesDistanceFastLod(input.cameraEye)
        }
    }

    override fun recordCommands(context: RenderFrameContext): Unit = with(context) {
        if (!look.enabled || environment.debugView != GpuDebugView.Off) return
        val maxDist = effectiveMaxDistance(environment)
        val surfaceChunks = chunks
        if (surfaceChunks != null && geometry.indexBuffer != null && geometry.elementCount == surfaceChunks.totalIndexCount) {
            recordChunked(context, surfaceChunks, maxDist)
            return
        }
        if (!culler.isVisible(viewProjection, look.origin, cameraEye, maxDist)) {
            culledFrames += 1L
            return
        }
        writeSunDirection(sun)
        val activePipeline = resolveActivePipeline(cameraEye)
        val needsDepth = samplesDepth && activePipeline === pipeline
        writeWaterUniforms(context, needsDepth, maxDist)

        recorder.bindPipeline(activePipeline)
        recorder.bindMaterial(BindingSemantic.Material, uniforms.binding(frameIndex))
        if (needsDepth) {
            sceneDepthBinding(activePipeline)?.let { recorder.bindMaterial(BindingSemantic.SceneDepth, it) }
        }
        drawGeometry(recorder)
        drawnFrames += 1L
    }

    private fun recordChunked(
        context: RenderFrameContext,
        surfaceChunks: SpatialSurfaceChunks,
        maxDist: Float,
    ): Unit = with(context) {
        val forceFast = fastPipeline != null && look.quality == StylizedWaterQuality.Fast
        val fastDist = if (fastPipeline != null) look.fastLodDistance else 0f
        val visibleCount = surfaceChunks.classifyVisible(
            viewProjection = viewProjection,
            origin = look.origin,
            eye = cameraEye,
            maxDistance = maxDist,
            fastLodDistance = fastDist,
            forceFast = forceFast,
            planes = frustumPlanes,
            outStates = chunkStates,
        )
        culledChunks += (surfaceChunks.chunkCount - visibleCount).toLong()
        if (visibleCount == 0) {
            culledFrames += 1L
            return
        }
        val standardCount = countChunkStates(chunkStates, surfaceChunks.chunkCount, CHUNK_STANDARD)
        val fastCount = visibleCount - standardCount
        drawnChunks += visibleCount.toLong()
        if (fastCount > 0 && !forceFast) {
            fastLodChunks += fastCount.toLong()
            if (standardCount == 0) fastLodFrames += 1L
        }
        writeSunDirection(sun)
        val needsDepth = samplesDepth && standardCount > 0
        writeWaterUniforms(context, needsDepth, maxDist)
        recorder.bindVertexBuffer(VERTEX_BINDING, geometry.vertexBuffer)
        recorder.bindIndexBuffer(requireNotNull(geometry.indexBuffer))
        val materialBinding = uniforms.binding(frameIndex)
        if (standardCount > 0) {
            recorder.bindPipeline(pipeline)
            recorder.bindMaterial(BindingSemantic.Material, materialBinding)
            if (needsDepth) {
                sceneDepthBinding(pipeline)?.let { recorder.bindMaterial(BindingSemantic.SceneDepth, it) }
            }
            drawWaterChunkRuns(recorder, surfaceChunks, chunkStates, CHUNK_STANDARD)
        }
        if (fastCount > 0) {
            val fast = requireNotNull(fastPipeline)
            recorder.bindPipeline(fast)
            recorder.bindMaterial(BindingSemantic.Material, materialBinding)
            drawWaterChunkRuns(recorder, surfaceChunks, chunkStates, CHUNK_FAST)
        }
        drawnFrames += 1L
    }

    private fun resolveActivePipeline(cameraEye: Vec3f): PipelineHandle = when {
        fastPipeline == null -> pipeline
        look.quality == StylizedWaterQuality.Fast -> fastPipeline
        usesDistanceFastLod(cameraEye) -> {
            fastLodFrames += 1L
            fastPipeline
        }
        else -> pipeline
    }

    private fun drawGeometry(recorder: CommandRecorder) {
        recorder.bindVertexBuffer(VERTEX_BINDING, geometry.vertexBuffer)
        val indices = geometry.indexBuffer
        if (indices != null) {
            recorder.bindIndexBuffer(indices)
            recorder.drawIndexed(geometry.elementCount)
        } else {
            recorder.draw(geometry.elementCount, 1)
        }
    }

    private fun effectiveDepthLodDistance(maxDist: Float): Float {
        val lodDist = if (fastPipeline != null && look.fastLodDistance > 0f && look.fastLodDistance.isFinite()) {
            look.fastLodDistance
        } else {
            0f
        }
        return when {
            maxDist > 0f && lodDist > 0f -> minOf(maxDist, lodDist)
            lodDist > 0f -> lodDist
            else -> maxDist
        }
    }

    private fun usesDistanceFastLod(cameraEye: Vec3f): Boolean {
        val lodDist = look.fastLodDistance
        return fastPipeline != null &&
            lodDist > 0f &&
            lodDist.isFinite() &&
            culler.distanceSquaredTo(look.origin, cameraEye) > lodDist * lodDist
    }

    private fun effectiveMaxDistance(env: GpuEnvironmentState): Float = when {
        look.maxDrawDistance > 0f && look.maxDrawDistance.isFinite() -> look.maxDrawDistance
        env.fogEnd > env.fogStart && env.fogEnd > 0f -> env.fogEnd
        else -> 0f
    }

    private fun writeWaterUniforms(context: RenderFrameContext, needsDepth: Boolean, maxDist: Float) = with(context) {
        val lightOverride = look.lightColorOverride
        activeLightR = lightOverride?.r ?: light.color.x
        activeLightG = lightOverride?.g ?: light.color.y
        activeLightB = lightOverride?.b ?: light.color.z
        activeAmbient = look.ambientOverride ?: light.ambient ?: DEFAULT_WATER_AMBIENT
        activeInverseVp = if (needsDepth && viewProjection.invertInto(inverseVp)) inverseVp else IDENTITY_MATRIX
        activeMaxDrawDistance = maxDist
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
            look: StylizedWaterLook,
            samplesDepth: Boolean,
            fastPipeline: PipelineHandle?,
            bounds: Aabb?,
            chunks: SpatialSurfaceChunks?,
        ): StylizedWaterRenderFeature = StylizedWaterRenderFeature(
            pipeline,
            uniforms,
            geometry,
            look,
            samplesDepth,
            fastPipeline,
            bounds,
            chunks,
        )
    }
}

private fun countChunkStates(states: ByteArray, count: Int, target: Byte): Int {
    var total = 0
    for (i in 0 until count) {
        if (states[i] == target) total += 1
    }
    return total
}

private fun drawWaterChunkRuns(
    recorder: CommandRecorder,
    surfaceChunks: SpatialSurfaceChunks,
    states: ByteArray,
    targetState: Byte,
) {
    var runStart = -1
    var runCount = 0
    for (i in 0 until surfaceChunks.chunkCount) {
        if (states[i] != targetState) continue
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
}
