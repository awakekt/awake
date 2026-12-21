/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.terrain.Heightmap
import com.awakekt.awake.asset.terrain.clipmap.TerrainClipmapConfig
import com.awakekt.awake.asset.terrain.clipmap.TerrainClipmapGeometry
import com.awakekt.awake.asset.terrain.clipmap.TerrainClipmapTracker
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.command.UniformBlock
import com.awakekt.awake.render.passes.ContentGeometry
import com.awakekt.awake.render.passes.RenderFrameContext
import com.awakekt.awake.render.pipeline.BindingSemantic
import com.awakekt.awake.render.renderer.UniformWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies zero-allocation AABB frustum culling, distance culling, automatic `Standard -> Fast` LOD
 * switching, and camera-aware `needsSceneDepth(GpuPassInput)` skipping across both Vulkan and WebGPU
 * clip spaces.
 */
class SurfaceBoundsCullingAndLodTest {
    private val waterBox = Aabb(Vec3f(-20f, -0.5f, -20f), Vec3f(20f, 0.5f, 20f))

    @Test
    fun waterFrustumDistanceCullingAndFastLodWorkInVulkanAndWebGpu() {
        for (clip in listOf(ClipSpace.Vulkan, ClipSpace.WebGpu)) {
            verifyWaterCullingAndLod(clip)
        }
    }

    private fun verifyWaterCullingAndLod(clip: ClipSpace) {
        val look = StylizedWaterLook(origin = Vec3f(0f, 0f, -50f)).apply {
            fastLodDistance = 120f
            maxDrawDistance = 0f // auto-follows linear fogEnd
        }
        val recorder = RecordingCommands()
        val uniforms = CountingUniforms()
        val feature = StylizedWaterRenderFeature(
            pipeline = StandardPipe,
            uniforms = uniforms,
            geometry = ContentGeometry(DummyBuffer, DummyBuffer, 6),
            look = look,
            samplesDepth = true,
            fastPipeline = FastPipe,
            bounds = waterBox,
        )
        val fogEnv = GpuEnvironmentState(fogStart = 70f, fogEnd = 300f)

        // 1. Visible within fastLodDistance (nearest edge at z=-30 -> 30 m): draws Standard + needs SceneDepth.
        val nearVp = viewProjection(Vec3f(0f, 10f, 0f), Vec3f(0f, 0f, -50f), clip)
        assertTrue(feature.needsSceneDepth(passInput(nearVp, Vec3f(0f, 10f, 0f), fogEnv)), "$clip: near visible water requires SceneDepth")
        feature.recordCommands(frameContext(nearVp, Vec3f(0f, 10f, 0f), fogEnv, recorder))
        assertSame(StandardPipe, recorder.lastPipeline, "$clip: near water uses Standard pipeline")
        assertEquals(1, uniforms.writes)

        // 2. Behind camera (+Z looking further +Z): culled completely, zero uniform writes, no SceneDepth!
        val awayVp = viewProjection(Vec3f(0f, 10f, 0f), Vec3f(0f, 0f, 50f), clip)
        assertFalse(feature.needsSceneDepth(passInput(awayVp, Vec3f(0f, 10f, 0f), fogEnv)), "$clip: behind-camera water must skip SceneDepth")
        feature.recordCommands(frameContext(awayVp, Vec3f(0f, 10f, 0f), fogEnv, recorder))
        assertEquals(1, uniforms.writes, "$clip: behind-camera water must not upload uniforms")
        assertEquals(1L, feature.culledFrames)

        // 3. Visible in frustum at 180 m (> fastLodDistance=120 m, < fogEnd=300 m): auto-switches to Fast + skips SceneDepth!
        val midEye = Vec3f(0f, 10f, 150f)
        val midVp = viewProjection(midEye, Vec3f(0f, 0f, -50f), clip)
        assertFalse(feature.needsSceneDepth(passInput(midVp, midEye, fogEnv)), "$clip: distant water on Fast LOD skips SceneDepth")
        feature.recordCommands(frameContext(midVp, midEye, fogEnv, recorder))
        assertSame(FastPipe, recorder.lastPipeline, "$clip: distant water uses Fast pipeline")
        assertEquals(1L, feature.fastLodFrames)

        // 4. Beyond linear fogEnd (nearest edge at z=-30, camera at z=350 -> 380 m > 300 m): CPU-culled!
        val farEye = Vec3f(0f, 10f, 350f)
        val farVp = viewProjection(farEye, Vec3f(0f, 0f, -50f), clip)
        assertFalse(feature.needsSceneDepth(passInput(farVp, farEye, fogEnv)), "$clip: water beyond fogEnd skips SceneDepth")
        val writesBeforeFar = uniforms.writes
        feature.recordCommands(frameContext(farVp, farEye, fogEnv, recorder))
        assertEquals(writesBeforeFar, uniforms.writes, "$clip: water beyond fogEnd must be culled")
        assertEquals(2L, feature.culledFrames)
    }

    @Test
    fun cloudLayerFrustumAndFadeEndCullingSkipsOffScreenAndFarSheets() {
        val look = CloudLayerLook(fadeStart = 100f, fadeEnd = 250f, origin = Vec3f(0f, -20f, -60f))
        val recorder = RecordingCommands()
        val uniforms = CountingUniforms()
        val feature = CloudLayerRenderFeature(
            pipeline = StandardPipe,
            uniforms = uniforms,
            geometry = ContentGeometry(DummyBuffer, DummyBuffer, 6),
            look = look,
            fastPipeline = FastPipe,
            bounds = waterBox,
        )

        val visibleVp = viewProjection(Vec3f(0f, 10f, 0f), Vec3f(0f, -20f, -60f), ClipSpace.WebGpu)
        feature.recordCommands(frameContext(visibleVp, Vec3f(0f, 10f, 0f), GpuEnvironmentState.Default, recorder))
        assertEquals(1L, feature.drawnFrames)

        val behindVp = viewProjection(Vec3f(0f, 10f, 0f), Vec3f(0f, -20f, 60f), ClipSpace.WebGpu)
        feature.recordCommands(frameContext(behindVp, Vec3f(0f, 10f, 0f), GpuEnvironmentState.Default, recorder))
        assertEquals(1L, feature.culledFrames)

        val farEye = Vec3f(0f, 10f, 320f)
        val farVp = viewProjection(farEye, Vec3f(0f, -20f, -60f), ClipSpace.WebGpu)
        feature.recordCommands(frameContext(farVp, farEye, GpuEnvironmentState.Default, recorder))
        assertEquals(2L, feature.culledFrames)
        assertEquals(1, uniforms.writes)
    }

    @Test
    fun spatialSurfaceChunksCullBehindCameraAndSplitWaterLodPerCell() {
        val grid = flatGridMesh(halfExtent = 192f, cellsPerAxis = 12, y = 0f)
        val partitioned = SpatialSurfaceChunks.partition(grid, DEFAULT_WATER_CHUNK_SIZE)
        val chunks = assertNotNull(partitioned.chunks, "384 m water sheet must partition into spatial cells")
        assertTrue(chunks.chunkCount >= 16, "expected multi-cell partition, got ${chunks.chunkCount}")

        val look = StylizedWaterLook().apply {
            fastLodDistance = 90f
            maxDrawDistance = 0f
        }
        val recorder = RecordingCommands()
        val uniforms = CountingUniforms()
        val feature = StylizedWaterRenderFeature.create(
            pipeline = StandardPipe,
            uniforms = uniforms,
            geometry = ContentGeometry(DummyBuffer, DummyBuffer, partitioned.geometry.indices.size),
            look = look,
            samplesDepth = true,
            fastPipeline = FastPipe,
            bounds = partitioned.geometry.bounds,
            chunks = chunks,
        )
        val fogEnv = GpuEnvironmentState(fogStart = 70f, fogEnd = 260f)

        // Camera standing INSIDE the 384 m sheet looking -Z: behind-camera +Z chunks cull while near/far -Z split Standard + Fast!
        val eye = Vec3f(0f, 10f, 0f)
        val vp = viewProjection(eye, Vec3f(0f, 0f, -50f), ClipSpace.WebGpu)
        assertTrue(feature.needsSceneDepth(passInput(vp, eye, fogEnv)))
        feature.recordCommands(frameContext(vp, eye, fogEnv, recorder))
        assertTrue(feature.culledChunks > 0L, "chunks behind/outside camera must be culled")
        assertTrue(feature.drawnChunks > 0L, "visible chunks in front must be drawn")
        assertTrue(feature.fastLodChunks > 0L, "distant visible chunks (>90 m) must downgrade to Fast LOD")
        assertTrue(StandardPipe in recorder.boundPipelines, "near chunks must use Standard pipeline")
        assertTrue(FastPipe in recorder.boundPipelines, "far chunks must use Fast pipeline")
        assertTrue(recorder.indexedIndicesDrawn < partitioned.geometry.indices.size, "only visible chunk indices should be drawn")

        // Camera outside sheet looking completely away -> every chunk culled, no SceneDepth, no uniform upload!
        val outsideEye = Vec3f(0f, 10f, 260f)
        val awayVp = viewProjection(outsideEye, Vec3f(0f, 0f, 360f), ClipSpace.WebGpu)
        val writesBefore = uniforms.writes
        assertFalse(feature.needsSceneDepth(passInput(awayVp, outsideEye, fogEnv)))
        feature.recordCommands(frameContext(awayVp, outsideEye, fogEnv, recorder))
        assertEquals(writesBefore, uniforms.writes)
    }

    @Test
    fun spatialCloudChunksCullBehindCameraWhenStandingInsideSheet() {
        val grid = flatGridMesh(halfExtent = 256f, cellsPerAxis = 8, y = -20f)
        val partitioned = SpatialSurfaceChunks.partition(grid, DEFAULT_CLOUD_CHUNK_SIZE)
        val chunks = assertNotNull(partitioned.chunks)
        val recorder = RecordingCommands()
        val feature = CloudLayerRenderFeature.create(
            pipeline = StandardPipe,
            uniforms = CountingUniforms(),
            geometry = ContentGeometry(DummyBuffer, DummyBuffer, partitioned.geometry.indices.size),
            look = CloudLayerLook(fadeStart = 120f, fadeEnd = 300f),
            fastPipeline = FastPipe,
            bounds = partitioned.geometry.bounds,
            chunks = chunks,
        )
        val vp = viewProjection(Vec3f(0f, 10f, 0f), Vec3f(0f, -20f, -60f), ClipSpace.Vulkan)
        feature.recordCommands(frameContext(vp, Vec3f(0f, 10f, 0f), GpuEnvironmentState.Default, recorder))
        assertTrue(feature.culledChunks > 0L)
        assertTrue(feature.drawnChunks > 0L)
        assertTrue(recorder.indexedIndicesDrawn < partitioned.geometry.indices.size)
    }

    @Test
    fun sunFlareNeedsSceneDepthSkipsWhenSunIsOffScreenOrBelowHorizon() {
        val look = SunFlareLook(enabled = true, intensity = 1f, sunVisibility = 1f, followsDirection = true)
        look.sunDirection.set(0f, 0.5f, -1f)
        val feature = SunFlareRenderFeature(StandardPipe, CountingUniforms(), look, occludeByDepth = true)
        val skyEnv = GpuEnvironmentState(showSky = true)

        val facingSun = viewProjection(Vec3f(0f, 0f, 0f), Vec3f(0f, 0.5f, -1f), ClipSpace.WebGpu)
        assertTrue(feature.needsSceneDepth(passInput(facingSun, Vec3f.ZERO, skyEnv)))

        val facingAway = viewProjection(Vec3f(0f, 0f, 0f), Vec3f(0f, -0.2f, 1f), ClipSpace.WebGpu)
        assertFalse(feature.needsSceneDepth(passInput(facingAway, Vec3f.ZERO, skyEnv)))

        look.sunDirection.set(0f, -0.3f, -1f)
        assertFalse(feature.needsSceneDepth(passInput(facingSun, Vec3f.ZERO, skyEnv)))

        // Identity matrix test stub stays conservatively true when sun is above horizon.
        look.sunDirection.set(0f, 0.5f, -1f)
        assertTrue(feature.needsSceneDepth(passInput(Mat4(), Vec3f.ZERO, skyEnv)))
    }

    @Test
    fun celestialFeatureSkipsFullScreenDrawWhenBothBodiesAreOffScreenOrHidden() {
        val look = CelestialLook(sunVisibility = 1f, moonVisibility = 1f, followsDirection = true).apply {
            sunDirection.set(0f, 1f, 0f)
        }
        val uniforms = CountingUniforms()
        val recorder = RecordingCommands()
        val feature = CelestialRenderFeature(StandardPipe, uniforms, look, sunTextured = false, moonTextured = false)
        val skyEnv = GpuEnvironmentState(showSky = true)

        // Looking horizontally toward -Z with sun at zenith (+Y) and moon at nadir (-Y): both ~90 deg outside frustum!
        val horizontalVp = viewProjection(Vec3f(0f, 0f, 0f), Vec3f(0f, 0f, -10f), ClipSpace.WebGpu)
        feature.recordCommands(frameContext(horizontalVp, Vec3f.ZERO, skyEnv, recorder))
        assertEquals(0, uniforms.writes, "off-screen sun and moon must skip full-screen pass")
        assertEquals(1L, feature.culledFrames)

        // Looking straight up at the sun -> draws!
        val upVp = viewProjection(Vec3f(0f, 0f, 0f), Vec3f(0f, 10f, -0.5f), ClipSpace.WebGpu)
        feature.recordCommands(frameContext(upVp, Vec3f.ZERO, skyEnv, recorder))
        assertEquals(1, uniforms.writes)
        assertEquals(1L, feature.drawnFrames)

        // Both visibilities 0 -> skips even when looking at the sun!
        look.sunVisibility = 0f
        look.moonVisibility = 0f
        feature.recordCommands(frameContext(upVp, Vec3f.ZERO, skyEnv, recorder))
        assertEquals(1, uniforms.writes)
        assertEquals(2L, feature.culledFrames)
    }

    @Test
    fun terrainDepthDrawRangesCullClipmapBlocksPerCascadeAndCameraDepth() {
        val config = TerrainClipmapConfig(ringCount = 3, ringResolution = 16, baseSpacing = 2f)
        val heightmap = Heightmap(FloatArray(64 * 64) { 0f }, 64, 64, Vec3f(4f, 1f, 4f))
        val encoded = heightmap.encodeForSampling()
        val totalIndices = TerrainClipmapGeometry.mergedClipmapBlocks(config).sumOf { it.indexCount }
        val feature = TerrainRenderFeature(
            pipeline = StandardPipe,
            uniforms = CountingUniforms(),
            geometry = ContentGeometry(DummyBuffer, DummyBuffer, totalIndices),
            tracker = TerrainClipmapTracker(config, heightmap),
            heightScale = encoded.scale,
            heightBias = encoded.bias,
            sampling = encoded.sampling,
        )
        val firstIndices = IntArray(256)
        val indexCounts = IntArray(256)

        // Tight orthographic shadow cascade covering only a small patch near origin -> culls outer clipmap blocks!
        val cascadeLens = Lens(
            eye = Vec3f(0f, 40f, 0.1f),
            center = Vec3f(0f, 0f, 0f),
            fovYRadians = 1f,
            near = 1f,
            far = 100f,
        ).apply {
            projection = Lens.Projection.Orthographic
            orthoHalfHeight = 16f
        }
        val cascadeVp = cascadeLens.viewProjectionMatrix(aspect = 1f, clipSpace = ClipSpace.WebGpu)
        val cascadeRuns = feature.depthDrawRanges(
            frameIndex = 0,
            environment = GpuEnvironmentState.Default,
            viewProjection = cascadeVp,
            cameraEye = Vec3f.ZERO,
            castingOnly = true,
            outFirstIndices = firstIndices,
            outIndexCounts = indexCounts,
        )
        assertTrue(cascadeRuns > 0, "cascade covering terrain center should emit visible runs")
        assertTrue(feature.lastDepthCulledBlocks > 0, "tight cascade must cull distant clipmap blocks")
        assertTrue(feature.lastDepthDrawnBlocks > 0)

        // Camera looking away from terrain -> 0 visible runs for standalone SceneDepth pass!
        val awayEye = Vec3f(0f, 10f, 500f)
        val awayVp = viewProjection(awayEye, Vec3f(0f, 10f, 600f), ClipSpace.Vulkan)
        val awayRuns = feature.depthDrawRanges(
            frameIndex = 0,
            environment = GpuEnvironmentState.Default,
            viewProjection = awayVp,
            cameraEye = awayEye,
            castingOnly = false,
            outFirstIndices = firstIndices,
            outIndexCounts = indexCounts,
        )
        assertEquals(0, awayRuns, "terrain completely behind camera must emit 0 SceneDepth draws")
    }

    private fun flatGridMesh(halfExtent: Float, cellsPerAxis: Int, y: Float): MeshGeometry {
        val vertsPerSide = cellsPerAxis + 1
        val stride = VertexFormat.PositionNormalColorUv.strideFloats
        val vertices = FloatArray(vertsPerSide * vertsPerSide * stride)
        val step = (halfExtent * 2f) / cellsPerAxis
        var vi = 0
        for (z in 0..cellsPerAxis) {
            for (x in 0..cellsPerAxis) {
                val base = vi * stride
                vertices[base] = -halfExtent + x * step
                vertices[base + 1] = y
                vertices[base + 2] = -halfExtent + z * step
                vertices[base + 4] = 1f
                vi++
            }
        }
        val indices = IntArray(cellsPerAxis * cellsPerAxis * 6)
        var ii = 0
        for (z in 0 until cellsPerAxis) {
            for (x in 0 until cellsPerAxis) {
                val v0 = z * vertsPerSide + x
                val v1 = v0 + 1
                val v2 = v0 + vertsPerSide
                val v3 = v2 + 1
                indices[ii++] = v0
                indices[ii++] = v2
                indices[ii++] = v1
                indices[ii++] = v1
                indices[ii++] = v2
                indices[ii++] = v3
            }
        }
        return MeshGeometry(vertices, indices, VertexFormat.PositionNormalColorUv)
    }

    private fun viewProjection(eye: Vec3f, center: Vec3f, clip: ClipSpace): Mat4 {
        val lens = Lens(eye = eye, center = center, fovYRadians = 1.0f, near = 0.5f, far = 1000f)
        return lens.viewProjectionMatrix(aspect = 1.5f, clipSpace = clip)
    }

    private fun passInput(vp: Mat4, eye: Vec3f, env: GpuEnvironmentState) = GpuPassInput(
        viewProjection = vp,
        cameraEye = eye,
        passUniforms = FloatArray(0),
        environment = env,
    )

    private fun frameContext(
        vp: Mat4,
        eye: Vec3f,
        env: GpuEnvironmentState,
        recorder: CommandRecorder,
    ): RenderFrameContext = object : RenderFrameContext {
        override val frameIndex: Int = 0
        override val surfaceWidth: Int = 320
        override val surfaceHeight: Int = 200
        override val groupedDrawCalls: Map<out PipelineHandle, List<PreparedDraw>> = emptyMap()
        override val primaryPipeline: PipelineHandle = StandardPipe
        override val viewProjection: Mat4 = vp
        override val cameraEye: Vec3f = eye
        override val environment: GpuEnvironmentState = env
        override val recorder: CommandRecorder = recorder
    }

    private object StandardPipe : PipelineHandle
    private object FastPipe : PipelineHandle
    private object DummyBuffer : BufferHandle
    private object DummyBinding : MaterialBinding

    private class CountingUniforms : UniformBlock {
        var writes = 0
        override fun binding(frameIndex: Int): MaterialBinding = DummyBinding
        override fun write(frameIndex: Int, fill: UniformWriter.() -> Unit) {
            writes++
        }
    }

    private class RecordingCommands : CommandRecorder {
        var lastPipeline: PipelineHandle? = null
        val boundPipelines = mutableSetOf<PipelineHandle>()
        var indexedIndicesDrawn = 0
        override fun bindPipeline(pipeline: PipelineHandle) {
            lastPipeline = pipeline
            boundPipelines.add(pipeline)
        }
        override fun bindMaterial(semantic: BindingSemantic, binding: MaterialBinding) = Unit
        override fun bindVertexBuffer(binding: Int, buffer: BufferHandle) = Unit
        override fun bindIndexBuffer(buffer: BufferHandle) = Unit
        override fun draw(vertexCount: Int, instanceCount: Int) = Unit
        override fun drawIndexed(indexCount: Int, instanceCount: Int) {
            indexedIndicesDrawn += indexCount * instanceCount
        }
        override fun drawIndexed(indexCount: Int, instanceCount: Int, firstIndex: Int) {
            indexedIndicesDrawn += indexCount * instanceCount
        }
    }
}
