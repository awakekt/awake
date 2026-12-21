/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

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
        override fun bindPipeline(pipeline: PipelineHandle) {
            lastPipeline = pipeline
        }
        override fun bindMaterial(semantic: BindingSemantic, binding: MaterialBinding) = Unit
        override fun bindVertexBuffer(binding: Int, buffer: BufferHandle) = Unit
        override fun bindIndexBuffer(buffer: BufferHandle) = Unit
        override fun draw(vertexCount: Int, instanceCount: Int) = Unit
        override fun drawIndexed(indexCount: Int, instanceCount: Int) = Unit
    }
}
