/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.parity

import com.awakekt.awake.core.animation.AnimationPose
import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.animation.SkinningMode
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.inverse
import com.awakekt.awake.engine.platform.HeadlessSurface
import com.awakekt.awake.engine.platform.dsl.AppSpecBuilder
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.ScenePassCompiler
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.passes.uniforms.skinnedMaterialFloats
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.render.testing.HeadlessRenderSession
import com.awakekt.awake.showcase.app.EngineShowcaseRenderPlan
import com.awakekt.awake.vulkan.application.VulkanEngine
import com.awakekt.awake.webgpu.webGpuHeadlessPlan
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * End-to-end headless GPU parity proof for Dual-Quaternion Skinning (DQS) on Vulkan (SPIR-V via
 * naga) and WebGPU (WGSL).
 *
 * Renders a two-bone cylinder twisted 160 degrees around its axis under [SkinningMode.Linear] and
 * [SkinningMode.DualQuaternion]. Under LBS, the 50/50 mid-ring collapses toward the centerline
 * ("candy-wrapper" pinch); under DQS, both Vulkan and WebGPU preserve the full cylinder waist width.
 */
class DualQuaternionSkinningParityTest {
    @Test
    fun vulkanDqsPreservesTwistedCylinderWaistWhereLbsCollapses() = verify(HeadlessUiBackend.Vulkan)

    @Test
    fun webGpuDqsPreservesTwistedCylinderWaistWhereLbsCollapses() = verify(HeadlessUiBackend.WebGpu)

    private fun verify(backend: HeadlessUiBackend) = runBlocking {
        open(backend).use { session ->
            val renderer = session.renderer
            val target = renderer.createRenderTarget(SIZE, SIZE)
            val mesh = renderer.createMesh(twistedCylinder())
            val material = renderer.createMaterial(SkinnedUniformLayout)
            try {
                val (pose, skin) = buildTwistedPose()
                val lbsPalette = pose.jointPalette(skin, SkinningMode.Linear)
                val dqsPalette = pose.jointPalette(skin, SkinningMode.DualQuaternion)
                val lens = Lens(eye = Vec3f(0f, 0f, 4f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 20f).apply {
                    projection = Lens.Projection.Orthographic
                    orthoHalfHeight = 1.6f
                }
                val preparer = (renderer as GpuDrawPreparationSource).gpuDrawPreparer

                suspend fun renderWaistWidthPixels(palette: FloatArray): Int {
                    val draw = RenderDrawCommand(
                        mesh = mesh,
                        material = material,
                        model = Mat4(),
                        extraUniformFloats = skinnedMaterialFloats(
                            palette = palette,
                            baseColorFactor = CYAN,
                            emissiveFactor = NO_EMISSIVE,
                            unlit = true,
                        ),
                    )
                    val compiled = ScenePassCompiler.compile(
                        lens = lens,
                        drawCalls = listOf(draw),
                        light = SceneLight(direction = Vec3f(0f, 0f, 1f), color = Vec3f(1f, 1f, 1f)),
                        environment = EnvironmentUniforms.Default.copy(shadowsEnabled = false),
                        clipSpace = renderer.clipSpace,
                        aspect = 1f,
                        drawPreparer = preparer,
                    )
                    renderer.renderToTexture(target, compiled)
                    val pixels = renderer.readPixels(target).data
                    // Measure bright cyan silhouette pixel width across the twisted waist (middle row y = SIZE/2).
                    val midY = SIZE / 2
                    var count = 0
                    for (x in 0 until SIZE) {
                        val base = (midY * SIZE + x) * 4
                        val g = pixels[base + 1].toInt() and 255
                        val b = pixels[base + 2].toInt() and 255
                        val a = pixels[base + 3].toInt() and 255
                        if (a > 120 && g > 120 && b > 120) count++
                    }
                    return count
                }

                val lbsWidth = renderWaistWidthPixels(lbsPalette)
                val dqsWidth = renderWaistWidthPixels(dqsPalette)
                println("$backend DQS vs LBS twisted-cylinder waist width: dqs=${dqsWidth}px lbs=${lbsWidth}px")
                assertTrue(
                    dqsWidth >= MIN_DQS_WAIST_PX,
                    "$backend: expected full DQS waist width >= $MIN_DQS_WAIST_PX px, got dqs=$dqsWidth lbs=$lbsWidth",
                )
                assertTrue(
                    dqsWidth >= lbsWidth * 2,
                    "$backend: expected DQS waist to preserve >= 2x width over LBS candy-wrapper collapse: dqs=$dqsWidth lbs=$lbsWidth",
                )
            } finally {
                renderer.waitIdle()
                mesh.destroy()
                material.destroy()
                target.destroy()
            }
        }
    }

    private suspend fun open(backend: HeadlessUiBackend): HeadlessRenderSession {
        val plan = EngineShowcaseRenderPlan.copy(contentFeatures = emptyList())
        if (backend == HeadlessUiBackend.WebGpu) return webGpuHeadlessPlan(plan, surface = HeadlessSurface(SIZE, SIZE))
        val ready = CompletableDeferred<Renderer>()
        val app = AppSpecBuilder().apply { ready { ready.complete(it) } }.build().createLifecycle()
        val engine = VulkanEngine(app, plan)
        engine.create(HeadlessSurface(SIZE, SIZE))
        val renderer = withTimeout(READY_TIMEOUT_MS) { ready.await() }
        return object : HeadlessRenderSession {
            override val renderer = renderer
            override fun close() = engine.dispose()
        }
    }

    private fun buildTwistedPose(): Pair<AnimationPose, Skin> {
        val bones = listOf(
            Bone(Vec3f(0f, -1f, 0f), Quat.IDENTITY, Vec3f.ONE, null, listOf(1), "Base"),
            Bone(Vec3f(0f, 2f, 0f), Quat.IDENTITY, Vec3f.ONE, null, emptyList(), "Top"),
        )
        val skeleton = Skeleton(bones, roots = listOf(0))
        val inv0 = Mat4().setTrs(Vec3f(0f, -1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!
        val inv1 = Mat4().setTrs(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f.ONE).inverse()!!
        val skin = Skin(listOf(0, 1), listOf(inv0, inv1))
        val pose = AnimationPose(skeleton)
        val twistRad = (160.0 * PI / 180.0).toFloat()
        pose.setBoneTransform(1, Vec3f(0f, 2f, 0f), Quat(0f, sin(twistRad * 0.5f), 0f, cos(twistRad * 0.5f)))
        return pose to skin
    }

    private fun twistedCylinder(): MeshGeometry {
        val fmt = VertexFormat.PositionNormalColorSkin
        val stride = fmt.strideFloats
        val sectors = 24
        val rings = 4
        val radius = 0.65f
        val cols = sectors + 1
        val verts = FloatArray((rings + 1) * cols * stride)
        for (r in 0..rings) {
            val t = r.toFloat() / rings
            val y = -1f + 2f * t
            val w1 = t
            val w0 = 1f - t
            for (s in 0..sectors) {
                val a = (s.toFloat() / sectors) * (2.0 * PI).toFloat()
                val cx = cos(a)
                val cz = sin(a)
                val b = (r * cols + s) * stride
                verts[b] = cx * radius
                verts[b + 1] = y
                verts[b + 2] = cz * radius
                verts[b + 3] = cx
                verts[b + 4] = 0f
                verts[b + 5] = cz
                verts[b + 6] = 1f
                verts[b + 7] = 1f
                verts[b + 8] = 1f
                verts[b + 9] = Float.fromBits(0)
                verts[b + 10] = Float.fromBits(1)
                verts[b + 11] = Float.fromBits(0)
                verts[b + 12] = Float.fromBits(0)
                verts[b + 13] = w0
                verts[b + 14] = w1
                verts[b + 15] = 0f
                verts[b + 16] = 0f
            }
        }
        val indices = IntArray(rings * sectors * 6)
        var p = 0
        for (r in 0 until rings) {
            for (s in 0 until sectors) {
                val a = r * cols + s
                val b = a + 1
                val c = (r + 1) * cols + s
                val d = c + 1
                indices[p++] = a
                indices[p++] = c
                indices[p++] = b
                indices[p++] = b
                indices[p++] = c
                indices[p++] = d
            }
        }
        return MeshGeometry(verts, indices, fmt)
    }

    private companion object {
        const val SIZE = 128
        const val MIN_DQS_WAIST_PX = 36
        const val READY_TIMEOUT_MS = 30_000L
        val CYAN = Color(0.2f, 0.9f, 0.95f, 1f)
        val NO_EMISSIVE = Color(0f, 0f, 0f, 0f)
    }
}
