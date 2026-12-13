/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaders

import com.awakekt.awake.asset.shaderdsl.AslShaderDefinition
import com.awakekt.awake.asset.shaderdsl.fullScreenTriangleCorner
import com.awakekt.awake.asset.shaderdsl.lit
import com.awakekt.awake.asset.shaderdsl.ndcToUv
import com.awakekt.awake.asset.shaderdsl.shader
import com.awakekt.awake.asset.shaderdsl.vec4
import com.awakekt.awake.core.geometry.GpuDataShape
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.render.pipeline.ShaderSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class AslShaderSetSharingTest {

    @Test
    fun backendsShareOneSourceWhenTheTextIsTheSame() {
        val set = aslShaderSet { uvShader(ClipSpace.WebGpu) }

        assertSame(set.vulkan, set.webGpu)
        assertEquals(set.webGpu.bindingsByGroup, set.vulkan.bindingsByGroup)
    }

    @Test
    fun backendsKeepTheirOwnSourceWhenTheClipSpaceChangesIt() {
        val set = aslShaderSet { uvShader(it) }

        assertNotEquals(text(set.vulkan), text(set.webGpu))
        assertEquals(uvShader(ClipSpace.Vulkan).emitWgsl(), text(set.vulkan))
        assertEquals(uvShader(ClipSpace.WebGpu).emitWgsl(), text(set.webGpu))
    }

    private fun text(stages: ShaderStages): String =
        (stages[ShaderStage.FRAGMENT] as ShaderSource.InlineText).sourceCode

    private fun uvShader(clipSpace: ClipSpace): AslShaderDefinition = shader("uv_sharing_test") {
        val out = varyings("Out")
        val uv by out.varying(GpuDataShape.Vec2, location = 0)
        vertex {
            val corner = fullScreenTriangleCorner()
            uv set ndcToUv(corner, clipSpace)
            out.position set vec4(corner, 0f.lit, 1f.lit)
        }
        fragment {
            colorOutput(vec4(uv, 0f.lit, 1f.lit))
        }
    }
}
