/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import kotlin.test.Test
import kotlin.test.assertEquals

class PreparedDrawDepthKeyTest {

    @Test
    fun prefersExplicitDepthRenderKeyWhenPresent() {
        val masked = DepthRenderKey.of(DepthCasterKind.SkinnedInstanced, AlphaMode.Masked)
        val draw = StubPreparedDraw(
            vertexFormat = VertexFormat.PositionNormalColor,
            depthRenderKey = masked,
        )
        assertEquals(masked, draw.resolvedDepthRenderKey())
    }

    @Test
    fun infersOpaqueDepthCasterKindFromBindingsAndVertexFormat() {
        val buffer = object : BufferHandle {}
        val binding = object : MaterialBinding {}

        assertEquals(
            DepthRenderKey.of(DepthCasterKind.Ordinary, AlphaMode.Opaque),
            StubPreparedDraw(vertexFormat = VertexFormat.PositionNormalColor).resolvedDepthRenderKey(),
        )
        assertEquals(
            DepthRenderKey.of(DepthCasterKind.Skinned, AlphaMode.Opaque),
            StubPreparedDraw(vertexFormat = VertexFormat.PositionNormalColorUvSkin).resolvedDepthRenderKey(),
        )
        assertEquals(
            DepthRenderKey.of(DepthCasterKind.Instanced, AlphaMode.Opaque),
            StubPreparedDraw(
                vertexFormat = VertexFormat.PositionNormalColorUv,
                instanceVertexBuffer = buffer,
            ).resolvedDepthRenderKey(),
        )
        assertEquals(
            DepthRenderKey.of(DepthCasterKind.Particle, AlphaMode.Opaque),
            StubPreparedDraw(
                vertexFormat = VertexFormat.PositionUv,
                instanceVertexBuffer = buffer,
                instanceFrameBuffer = buffer,
            ).resolvedDepthRenderKey(),
        )
        assertEquals(
            DepthRenderKey.of(DepthCasterKind.SkinnedInstanced, AlphaMode.Opaque),
            StubPreparedDraw(
                vertexFormat = VertexFormat.PositionNormalColorUvSkin,
                instanceVertexBuffer = buffer,
                jointPaletteBinding = binding,
            ).resolvedDepthRenderKey(),
        )
    }

    private class StubPreparedDraw(
        override val vertexFormat: VertexFormat?,
        override val depthRenderKey: DepthRenderKey? = null,
        override val instanceVertexBuffer: BufferHandle? = null,
        override val instanceFrameBuffer: BufferHandle? = null,
        override val jointPaletteBinding: MaterialBinding? = null,
    ) : PreparedDraw {
        override val pipeline: PipelineHandle = object : PipelineHandle {}
        override val materialBinding: MaterialBinding = object : MaterialBinding {}
        override val vertexBuffer: BufferHandle = object : BufferHandle {}
        override val indexBuffer: BufferHandle? = null
        override val elementCount: Int = 3
    }
}
