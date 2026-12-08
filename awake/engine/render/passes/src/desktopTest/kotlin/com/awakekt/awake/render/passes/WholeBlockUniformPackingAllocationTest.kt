/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.GpuDebugView
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.uniforms.DrawBlockWriters
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.ParticleExtraUniformLayout
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.passes.uniforms.SpriteFields
import com.awakekt.awake.render.passes.uniforms.TrailFields
import com.awakekt.awake.render.passes.uniforms.WorldTextFields
import com.awakekt.awake.render.passes.uniforms.sceneLightUniforms
import com.awakekt.awake.render.pipeline.InstancedDrawKind
import com.awakekt.awake.render.renderer.SkinnedMaterialLayout
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies that packing whole-block uniforms (`RenderDrawCommand.uniformFloats` and
 * `instancedUniformFloats`) through a renderer's [DrawBlockWriters] produces identical floats to
 * fresh packing while allocating 0 B/draw with escape analysis disabled (#1742).
 */
class WholeBlockUniformPackingAllocationTest {

    @Test
    fun packingWholeBlocksWithWritersMatchesFreshPacking() {
        val writers = DrawBlockWriters()
        for (case in singleCases) assertSingleCaseMatches(case, writers)
        for (case in instancedCases) assertInstancedCaseMatches(case, writers)
    }

    @Test
    fun packingWholeBlocksWithWritersAllocatesNothingPerDraw() {
        val diagnostics = ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean::class.java)
        assertEquals("false", diagnostics.getVMOption("DoEscapeAnalysis").value, "this gate needs -XX:-DoEscapeAnalysis")
        val writers = DrawBlockWriters()
        val movingEye = Vec3f(0f, 5f, 10f)
        for (case in singleCases) assertSingleCaseZeroAlloc(case, writers, movingEye)
        for (case in instancedCases) assertInstancedCaseZeroAlloc(case, writers, movingEye)
    }

    private fun assertSingleCaseMatches(case: SingleCase, writers: DrawBlockWriters) {
        for (draw in case.draws) {
            val fresh = draw.uniformFloats(
                case.materialFloats, viewProjection, cameraEye, lightPayload, case.cascades,
                fogColor, FOG_DENSITY, cameraForward, GpuDebugView.Off, EXPOSURE, true,
            )
            val kept = draw.uniformFloats(
                case.materialFloats, viewProjection, cameraEye, lightPayload, case.cascades,
                fogColor, FOG_DENSITY, cameraForward, GpuDebugView.Off, EXPOSURE, true, writers,
            )
            assertContentEquals(fresh, kept, "${case.name}: writers must pack the exact same whole block")
        }
    }

    private fun assertInstancedCaseMatches(case: InstancedCase, writers: DrawBlockWriters) {
        for (draw in case.draws) {
            val fresh = draw.instancedUniformFloats(
                case.kind, viewProjection, lightPayload, cameraEye, case.cascades, fogColor, FOG_DENSITY,
                case.materialFloats, cameraForward, GpuDebugView.Off, EXPOSURE, true,
            )
            val kept = draw.instancedUniformFloats(
                case.kind, viewProjection, lightPayload, cameraEye, case.cascades, fogColor, FOG_DENSITY,
                case.materialFloats, cameraForward, GpuDebugView.Off, EXPOSURE, true, writers,
            )
            assertContentEquals(fresh, kept, "${case.name}: writers must pack the exact same instanced whole block")
        }
    }

    private fun assertSingleCaseZeroAlloc(case: SingleCase, writers: DrawBlockWriters, movingEye: Vec3f) {
        val fresh = readAllocation(PACKS) {
            var sink = 0
            for (i in 0 until PACKS) {
                val draw = case.draws[i % case.draws.size]
                movingEye.x = i * 0.01f
                sink += draw.uniformFloats(
                    case.materialFloats, viewProjection, movingEye, lightPayload, case.cascades,
                    fogColor, FOG_DENSITY, cameraForward, GpuDebugView.Off, EXPOSURE, true,
                ).size
            }
            assertTrue(sink > 0)
        }
        val kept = readAllocation(PACKS) {
            var sink = 0
            for (i in 0 until PACKS) {
                val draw = case.draws[i % case.draws.size]
                movingEye.x = i * 0.01f
                sink += draw.uniformFloats(
                    case.materialFloats, viewProjection, movingEye, lightPayload, case.cascades,
                    fogColor, FOG_DENSITY, cameraForward, GpuDebugView.Off, EXPOSURE, true, writers,
                ).size
            }
            assertTrue(sink > 0)
        }
        println("whole-block ${case.name}: ${fresh.perUnit} B/draw without writers -> ${kept.perUnit} B/draw with writers")
        assertTrue(fresh.perUnit > 0L, "${case.name}: fresh path baseline must measure non-zero allocations")
        assertAllocatesNothing(kept, "whole-block ${case.name} with DrawBlockWriters")
    }

    private fun assertInstancedCaseZeroAlloc(case: InstancedCase, writers: DrawBlockWriters, movingEye: Vec3f) {
        val fresh = readAllocation(PACKS) {
            var sink = 0
            for (i in 0 until PACKS) {
                val draw = case.draws[i % case.draws.size]
                movingEye.x = i * 0.01f
                sink += draw.instancedUniformFloats(
                    case.kind, viewProjection, lightPayload, movingEye, case.cascades, fogColor, FOG_DENSITY,
                    case.materialFloats, cameraForward, GpuDebugView.Off, EXPOSURE, true,
                ).size
            }
            assertTrue(sink > 0)
        }
        val kept = readAllocation(PACKS) {
            var sink = 0
            for (i in 0 until PACKS) {
                val draw = case.draws[i % case.draws.size]
                movingEye.x = i * 0.01f
                sink += draw.instancedUniformFloats(
                    case.kind, viewProjection, lightPayload, movingEye, case.cascades, fogColor, FOG_DENSITY,
                    case.materialFloats, cameraForward, GpuDebugView.Off, EXPOSURE, true, writers,
                ).size
            }
            assertTrue(sink > 0)
        }
        println("whole-block instanced ${case.name}: ${fresh.perUnit} B/draw without writers -> ${kept.perUnit} B/draw with writers")
        assertTrue(fresh.perUnit > 0L, "${case.name}: fresh instanced baseline must measure non-zero allocations")
        assertAllocatesNothing(kept, "whole-block instanced ${case.name} with DrawBlockWriters")
    }

    private class SingleCase(
        val name: String,
        val materialFloats: Int,
        val cascades: com.awakekt.awake.render.command.GpuShadowCascadeData?,
        val draws: List<RenderDrawCommand>,
    )

    private class InstancedCase(
        val name: String,
        val kind: InstancedDrawKind,
        val materialFloats: Int,
        val cascades: com.awakekt.awake.render.command.GpuShadowCascadeData?,
        val draws: List<RenderDrawCommand>,
    )

    private companion object {
        const val PACKS = 4_000
        const val FOG_DENSITY = 0.02f
        const val EXPOSURE = 1.2f

        val viewProjection = Mat4().translate(1f, 2f, -3f)
        val cameraEye = Vec3f(2f, 5f, 10f)
        val cameraForward = Vec3f(0f, -0.2f, -0.98f)
        val fogColor = Color(0.2f, 0.3f, 0.4f, 1f)
        val sun = SceneLight(direction = Vec3f(0.4f, 1f, 0.3f), color = Vec3f(1f, 0.95f, 0.9f))
        val lens = Lens(eye = cameraEye, center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 200f)
        val cascades = shadowCascadeUniforms(sun, lens, 1f, ClipSpace.WebGpu)
        val lightPayload = sceneLightUniforms(sun, cameraEye).packed

        fun mesh(vertexFormat: VertexFormat) = object : Mesh {
            override val format = vertexFormat
            override val sizeBytes = 0L
            override fun destroy() = Unit
        }

        val material = object : Material {
            override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
            override fun destroy() = Unit
        }

        fun draws(
            format: VertexFormat,
            payloadFloats: Int,
            fadeAlternating: Boolean = true,
        ): List<RenderDrawCommand> {
            val mesh = mesh(format)
            return List(4) { index ->
                RenderDrawCommand(
                    mesh = mesh,
                    material = material,
                    model = Mat4().translate(index.toFloat(), 0.5f, -index.toFloat()),
                    extraUniformFloats = FloatArray(payloadFloats) { 0.01f * (it + index + 1) },
                ).apply {
                    fadeOpacity = if (fadeAlternating && index % 2 == 0) 0.5f else 1f
                }
            }
        }

        // Mixes full SkinnedMaterialLayout payloads and shorter raw joint palettes to verify tail zeroing across resets.
        val skinnedMixedDraws: List<RenderDrawCommand> = run {
            val mesh = mesh(VertexFormat.PositionNormalColorSkin)
            listOf(
                RenderDrawCommand(
                    mesh = mesh,
                    material = material,
                    model = Mat4().translate(1f, 0f, 0f),
                    extraUniformFloats = FloatArray(SkinnedMaterialLayout.total) { 0.02f * (it + 1) },
                ).apply {
                    fadeOpacity = 0.6f
                },
                RenderDrawCommand(
                    mesh = mesh,
                    material = material,
                    model = Mat4().translate(2f, 0f, 0f),
                    extraUniformFloats = FloatArray(32) { 0.05f * (it + 1) },
                ).apply {
                    fadeOpacity = 1f
                },
            )
        }

        val singleCases = listOf(
            SingleCase(
                "lit-shadow",
                MaterialUniformLayouts.LitShadow.total,
                cascades,
                draws(VertexFormat.PositionNormalColor, MaterialUniformLayouts.PbrMaterial.total),
            ),
            SingleCase(
                "textured-pbr",
                MaterialUniformLayouts.PbrTextured.total,
                cascades,
                draws(VertexFormat.PositionNormalColorUv, MaterialUniformLayouts.PbrTexturedMaterial.total),
            ),
            SingleCase(
                "skinned",
                MaterialUniformLayouts.LitShadow.total,
                null,
                skinnedMixedDraws,
            ),
            SingleCase(
                "lit",
                MaterialUniformLayouts.Lit.total,
                null,
                draws(VertexFormat.PositionNormalColor, MaterialUniformLayouts.PbrMaterial.total, fadeAlternating = false),
            ),
            SingleCase(
                "primary",
                MaterialUniformLayouts.Primary.total,
                null,
                draws(VertexFormat.PositionNormalColor, 0, fadeAlternating = false),
            ),
            SingleCase(
                "sprite",
                com.awakekt.awake.render.passes.uniforms.SpriteUniformLayout.total,
                null,
                draws(VertexFormat.PositionUv, SpriteFields.UvTransform.floats + SpriteFields.Tint.floats, fadeAlternating = false),
            ),
            SingleCase(
                "world-text",
                com.awakekt.awake.render.passes.uniforms.WorldTextUniformLayout.total,
                null,
                draws(VertexFormat.PositionUvColor, WorldTextFields.Tint.floats + WorldTextFields.Field.floats, fadeAlternating = false),
            ),
            SingleCase(
                "trail",
                com.awakekt.awake.render.passes.uniforms.TrailUniformLayout.total,
                null,
                draws(VertexFormat.PositionRgbaUv, TrailFields.Tint.floats, fadeAlternating = false),
            ),
        )

        val instancedCases = listOf(
            InstancedCase(
                "particle",
                InstancedDrawKind.Particle,
                0,
                null,
                draws(VertexFormat.PositionUv, ParticleExtraUniformLayout.total, fadeAlternating = false),
            ),
            InstancedCase(
                "plain-textured",
                InstancedDrawKind.Plain,
                MaterialUniformLayouts.PbrTextured.total,
                cascades,
                draws(VertexFormat.PositionNormalColorUv, MaterialUniformLayouts.PbrTexturedMaterial.total),
            ),
            InstancedCase(
                "plain-lit-shadow",
                InstancedDrawKind.Plain,
                MaterialUniformLayouts.LitShadow.total,
                cascades,
                draws(VertexFormat.PositionNormalColor, MaterialUniformLayouts.PbrMaterial.total),
            ),
            InstancedCase(
                "plain-unshadowed",
                InstancedDrawKind.Plain,
                MaterialUniformLayouts.Lit.total,
                null,
                draws(VertexFormat.PositionNormalColor, 0),
            ),
            InstancedCase(
                "skinned-shadowed",
                InstancedDrawKind.Skinned,
                MaterialUniformLayouts.LitShadow.total,
                cascades,
                draws(VertexFormat.PositionNormalColorSkin, MaterialUniformLayouts.PbrMaterial.total),
            ),
            InstancedCase(
                "skinned-unshadowed",
                InstancedDrawKind.Skinned,
                MaterialUniformLayouts.Lit.total,
                null,
                draws(VertexFormat.PositionNormalColorSkin, 0),
            ),
        )
    }
}
