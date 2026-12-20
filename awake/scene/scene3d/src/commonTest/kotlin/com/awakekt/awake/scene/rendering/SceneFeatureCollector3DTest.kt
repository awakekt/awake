/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals

class SceneFeatureCollector3DTest {
    @Test
    fun collectsAuthoredDrawsInOrderAndClearsScratchBetweenFrames() {
        val world = World()
        val camera = Camera(Lens(eye = Vec3f(0f, 0f, 5f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 100f))
        val drawA = RenderDrawCommand(fakeMesh(), fakeMaterial(), Mat4())
        val drawB = RenderDrawCommand(fakeMesh(), fakeMaterial(), Mat4())
        val lightA = SceneLight(direction = Vec3f(0f, 1f, 0f), color = Vec3f(1f, 0.9f, 0.8f))
        val lightB = SceneLight(direction = Vec3f(1f, 0f, 0f), color = Vec3f(0.2f, 0.3f, 0.4f))
        val envB = EnvironmentUniforms(exposure = 1.5f)
        var emitFirst = true

        val featureA = object : RenderFeature3D {
            override fun collect(world: World, context: RenderFeatureContext3D): RenderContribution = RenderContribution(
                draws = if (emitFirst) listOf(drawA) else emptyList(),
                light = if (emitFirst) lightA else null,
            )
        }
        val featureB = object : RenderFeature3D {
            override fun collect(world: World, context: RenderFeatureContext3D): RenderContribution = RenderContribution(
                draws = listOf(drawB),
                light = lightB,
                environment = envB,
            )
        }

        val collector = SceneFeatureCollector3D(ClipSpace.WebGpu, listOf(featureA, featureB))
        val first = collector.collect(world, camera, elapsedTimeSeconds = 0f, viewportAspect = 1f)
        assertEquals(listOf(drawA, drawB), first.authoredDraws)
        assertEquals(lightA, first.light, "first non-null authored light wins")
        assertEquals(envB, first.environment)

        emitFirst = false
        val second = collector.collect(world, camera, elapsedTimeSeconds = 0.016f, viewportAspect = 1f)
        assertEquals(listOf(drawB), second.authoredDraws, "reused scratch list must clear previous frame's draws")
        assertEquals(lightB, second.light, "later feature light applies when earlier returns null")
        assertEquals(envB, second.environment)
    }

    private fun fakeMesh(): Mesh = object : Mesh {
        override val format = VertexFormat.PositionUv
        override val sizeBytes: Long = 0
        override fun destroy() = Unit
    }

    private fun fakeMaterial(): Material = object : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }
}
