/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.asset.shaderdsl.AslShaderDefinition
import com.awakekt.awake.asset.shaderdsl.bindingsForGroup
import com.awakekt.awake.core.geometry.GpuDataShape
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.ParticleDrawLayout
import com.awakekt.awake.render.passes.uniforms.SpriteDrawLayout
import com.awakekt.awake.render.passes.uniforms.TrailDrawLayout
import com.awakekt.awake.render.passes.uniforms.WorldTextDrawLayout
import com.awakekt.awake.render.pipeline.FRAME_UNIFORM_BINDING
import com.awakekt.awake.render.pipeline.GroupBindings
import com.awakekt.awake.render.renderer.SkinnedDrawLayout
import com.awakekt.awake.render.renderer.UniformField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Asserts the WGSL `Uniforms` and `FrameUniforms` structs are what [MaterialUniformLayouts.LitShadowDraw]
 * and [MaterialUniformLayouts.Frame] describe, declaration for declaration -- name, type and
 * array length.
 *
 * `shadow_depth.wgsl` deliberately binds `lit_shadow.wgsl`'s buffer rather than owning a second
 * uniform scheme, so its struct must be a byte-identical prefix of that shader's. Nothing
 * enforced that. When point lights were added to `lit_shadow.wgsl`, `shadow_depth.wgsl` was not
 * updated, which moved `lightMvp` from float offset 56 to 24: the depth pre-pass transformed
 * every vertex by a matrix assembled out of light positions and colours and wrote an empty
 * shadow map. Nothing failed to compile and nothing failed to run -- shadows just stopped.
 *
 * A three-way agreement, so no single edit can drift unnoticed: the layout is the source of
 * truth for the buffer's size and write order, `lit_shadow.wgsl` must match it exactly, and
 * `shadow_depth.wgsl` must match its leading fields.
 *
 * The expected WGSL is DERIVED from the layout rather than written out here. A hand-written
 * copy would be one more declaration of the same struct, drifting the same way the others did.
 * That also makes the check total: an offset moves when a field is renamed, retyped, or
 * resized, and deriving from [UniformField]'s own `type`/`count` catches all three, where
 * comparing field names alone caught only the first.
 *
 * Since 2026-08-24 ASL's field list is DERIVED from the layouts too
 * (`ShadowUniforms.kt`'s `fieldsFrom`), and the loop bound reads `MAX_POINT_LIGHTS` itself,
 * so the chain is closed at the source: layout -> ASL struct -> committed WGSL. This test is
 * now a regression witness over that chain rather than the only thing holding it together --
 * it stays because it is the one check reading the actual synced artifact off the classpath,
 * which would catch a broken record/sync step that every upstream link is blind to.
 *
 * Desktop-only: it reads the shaders off the test runtime classpath.
 */
class ShaderUniformStructTest {
    @Test
    fun spriteUniformsMatchTheUnlitShader() {
        val fields = SpriteDrawLayout.fields.map { "${it.name} : ${it.wgslType()}" }
        assertEquals(fields, uniformStructFields(SpriteShader))
    }

    @Test
    fun migratedSceneShadersMatchTheirDrawLayoutsAndFrameBlock() {
        val frameExpected = MaterialUniformLayouts.Frame.fields.map { "${it.name} : ${it.wgslType()}" }
        val pairs = listOf(
            LitShader to MaterialUniformLayouts.LitDraw,
            InstancedShader to MaterialUniformLayouts.InstancedDraw,
            SkinnedShader to SkinnedDrawLayout,
            SkinnedTexturedShader to SkinnedDrawLayout,
            SkinnedInstancedShader to MaterialUniformLayouts.InstancedDraw,
            SkinnedInstancedTexturedShader to MaterialUniformLayouts.PbrTexturedDraw,
            SkinnedInstancedTexturedSolidShader to MaterialUniformLayouts.PbrTexturedDraw,
            skinnedInstancedSimpleLitTexturedShader() to MaterialUniformLayouts.PbrTexturedDraw,
            skinnedInstancedSimpleLitTexturedSolidShader() to MaterialUniformLayouts.PbrTexturedDraw,
            SpriteShader to SpriteDrawLayout,
            WorldTextShader to WorldTextDrawLayout,
            TrailShader to TrailDrawLayout,
            ParticleShader to ParticleDrawLayout,
            terrainShader(ClipSpace.Vulkan) to TerrainUniformLayout.Draw,
            pagedTerrainShader(ClipSpace.Vulkan) to PagedTerrainUniformLayout.Draw,
        )
        pairs.forEach { (shader, layout) ->
            assertEquals(
                layout.fields.map { "${it.name} : ${it.wgslType()}" },
                uniformStructFields(shader),
                "${shader.name} Uniforms struct drifted from its draw layout",
            )
            assertEquals(
                frameExpected,
                structFields(shader, "FrameUniforms"),
                "${shader.name} FrameUniforms struct drifted from MaterialUniformLayouts.Frame",
            )
            val group0 = shader.bindingsForGroup(0)
            assertEquals(
                MaterialUniformLayouts.Frame.total * Float.SIZE_BYTES.toLong(),
                group0?.uniformBufferSize(FRAME_UNIFORM_BINDING),
                "${shader.name} must bind FRAME_UNIFORM_BINDING in group 0",
            )
        }
        assertEquals(GroupBindings.ParticleMaterial, ParticleShader.bindingsForGroup(0))
    }

    @Test
    fun skinnedInstancedTexturedDepthShadersMatchPbrTexturedDrawPrefix() {
        val texturedExpected = MaterialUniformLayouts.PbrTexturedDraw.fields.map { "${it.name} : ${it.wgslType()}" }
        val opaqueDepth = uniformStructFields(SkinnedInstancedTexturedShadowDepthShader)
        assertEquals(
            texturedExpected.take(opaqueDepth.size),
            opaqueDepth,
            "skinned_instanced_textured_shadow_depth Uniforms must be a leading prefix of PbrTexturedDraw",
        )
        assertEquals(listOf(0), SkinnedInstancedTexturedShadowDepthShader.bindingsForGroup(0)?.entries?.map { it.binding })
        assertEquals(
            texturedExpected,
            uniformStructFields(SkinnedInstancedMaskedTexturedDepthShader),
            "skinned_instanced_textured_shadow_depth_masked Uniforms must match PbrTexturedDraw",
        )
        assertEquals(
            listOf(0, 1, 2),
            SkinnedInstancedMaskedTexturedDepthShader.bindingsForGroup(0)?.entries?.map { it.binding },
        )
    }

    @Test
    fun litShadowsStructIsExactlyWhatTheKotlinLayoutDeclares() {
        assertEquals(
            expectedFields(),
            // Either backend: the uniform block is the same in both, only the shadow lookup differs.
            uniformStructFields(litShadowShader(ClipSpace.Vulkan)),
            "lit_shadow.wgsl's Uniforms struct and LitShadowDraw disagree. They size " +
                "and order the same buffer, so whichever one changed has to be matched in the " +
                "other -- and check shadow_depth.wgsl too, it binds this same buffer.",
        )
    }

    @Test
    fun shadowDepthsStructIsALeadingPrefixOfLitShadows() {
        val depth = uniformStructFields(ShadowDepthShader)
        assertEquals(
            expectedFields().take(depth.size),
            depth,
            "shadow_depth.wgsl's Uniforms struct is no longer a prefix of lit_shadow.wgsl's, so " +
                "every field past the first difference reads at the wrong offset from the " +
                "buffer it shares with that shader. The pass still compiles and still runs; the " +
                "shadow map just comes out empty.",
        )
    }

    /** What the camera, light and cascades decide sits in the frame block, in both lit shaders. */
    @Test
    fun theFrameStructIsExactlyWhatTheKotlinLayoutDeclares() {
        val expected = MaterialUniformLayouts.Frame.fields.map { "${it.name} : ${it.wgslType()}" }
        assertEquals(expected, structFields(litShadowShader(ClipSpace.Vulkan), "FrameUniforms"))
        assertEquals(expected, structFields(texturedShader(ClipSpace.Vulkan), "FrameUniforms"))
    }

    /** A depth pass that reads only its cascade binds no frame block. */
    @Test
    fun shadowDepthDeclaresNoUseOfTheFrameBlock() {
        assertEquals(listOf(0), ShadowDepthShader.bindingsForGroup(0)?.entries?.map { it.binding })
    }

    /** [MaterialUniformLayouts.LitShadowDraw] as the WGSL declarations a shader must spell out to match it. */
    private fun expectedFields(): List<String> =
        MaterialUniformLayouts.LitShadowDraw.fields.map { "${it.name} : ${it.wgslType()}" }

    private fun UniformField.wgslType(): String {
        val element = when (type) {
            GpuDataShape.Mat4 -> "mat4x4<f32>"
            GpuDataShape.Vec4 -> "vec4f"
            // Deliberately not a full GpuDataShape mapping: only the shapes these shaders
            // actually use are spelled here, so a new one has to be named rather than guessed.
            else -> fail("No WGSL spelling for $type ($name) -- add one when a shader uses it.")
        }
        return if (count > 1) "array<$element, $count>" else element
    }

    /** Each `name : type` inside the shader's `Uniforms` struct, comments and spacing removed. */
    private fun uniformStructFields(shader: AslShaderDefinition): List<String> = structFields(shader, "Uniforms")

    private fun structFields(shader: AslShaderDefinition, struct: String): List<String> = shader.emitWgsl()
        .substringAfter("struct $struct {")
        .substringBefore("}")
        .lineSequence()
        .map { it.substringBefore("//").trim().removeSuffix(",") }
        .filter { it.contains(':') }
        .map { "${it.substringBefore(':').trim()} : ${it.substringAfter(':').trim()}" }
        .toList()
}
