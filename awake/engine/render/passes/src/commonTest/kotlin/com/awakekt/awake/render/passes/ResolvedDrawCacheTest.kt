/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ResolvedDrawCacheTest {

    @Test
    fun reusesMatchingPacketAndRebuildsOnAnyFieldChange() {
        val cache = ResolvedDrawCache()
        val draw = MutablePreparedDraw()

        val first = cache.resolve(ResolvedDrawCache.SINGLE, 0, draw)
        val second = cache.resolve(ResolvedDrawCache.SINGLE, 0, draw)

        assertSame(first, second)
        assertEquals(1L, cache.built)
        assertEquals(1L, cache.reused)

        draw.instances = 4
        val afterInstances = cache.resolve(ResolvedDrawCache.SINGLE, 0, draw)
        assertNotSame(first, afterInstances)
        assertEquals(4, afterInstances.instances)
        assertEquals(2L, cache.built)

        draw.depthSortKey = 9f
        val afterSort = cache.resolve(ResolvedDrawCache.SINGLE, 0, draw)
        assertNotSame(afterInstances, afterSort)
        assertEquals(3L, cache.built)
    }

    @Test
    fun isolatesKindsAndFrameIndices() {
        val cache = ResolvedDrawCache()
        val draw = MutablePreparedDraw()

        val singleF0 = cache.resolve(ResolvedDrawCache.SINGLE, 0, 0, draw)
        val singleF1 = cache.resolve(ResolvedDrawCache.SINGLE, 1, 0, draw)
        val instancedF0 = cache.resolve(ResolvedDrawCache.INSTANCED, 0, 0, draw)
        val edgeF0 = cache.resolve(ResolvedDrawCache.EDGE, 0, 0, draw)

        assertNotSame(singleF0, singleF1)
        assertNotSame(singleF0, instancedF0)
        assertNotSame(singleF0, edgeF0)
        assertSame(singleF0, cache.resolve(ResolvedDrawCache.SINGLE, 0, 0, draw))
        assertSame(singleF1, cache.resolve(ResolvedDrawCache.SINGLE, 1, 0, draw))
        assertSame(instancedF0, cache.resolve(ResolvedDrawCache.INSTANCED, 0, 0, draw))
        assertSame(edgeF0, cache.resolve(ResolvedDrawCache.EDGE, 0, 0, draw))
        assertEquals(4L, cache.built)
        assertEquals(4L, cache.reused)

        cache.clear()
        assertNotSame(singleF0, cache.resolve(ResolvedDrawCache.SINGLE, 0, 0, draw))
        assertEquals(5L, cache.built)
    }

    @Test
    fun customBindingComparatorReusesWrappedHandles() {
        val nativeHandle = Any()
        val otherHandle = Any()
        val cache = ResolvedDrawCache { a, b ->
            a is WrappedBinding && b is WrappedBinding && a.token === b.token
        }
        val depthKey = DepthRenderKey(DepthCasterKind.Ordinary, AlphaMode.Opaque)
        val depthPipeline = object : PipelineHandle {}
        val draw = MutablePreparedDraw(materialBinding = WrappedBinding(nativeHandle))

        val first = cache.resolve(
            kind = ResolvedDrawCache.SINGLE,
            slot = 0,
            draw = draw,
            depthRenderKey = depthKey,
            alphaCutoff = 0.5f,
            depthPipeline = depthPipeline,
            depthMaterialBinding = WrappedBinding(nativeHandle),
            depthJointPaletteBinding = null,
        )
        draw.materialBinding = WrappedBinding(nativeHandle)
        val second = cache.resolve(
            kind = ResolvedDrawCache.SINGLE,
            slot = 0,
            draw = draw,
            depthRenderKey = depthKey,
            alphaCutoff = 0.5f,
            depthPipeline = depthPipeline,
            depthMaterialBinding = WrappedBinding(nativeHandle),
            depthJointPaletteBinding = null,
        )
        assertSame(first, second)

        draw.materialBinding = WrappedBinding(otherHandle)
        val third = cache.resolve(
            kind = ResolvedDrawCache.SINGLE,
            slot = 0,
            draw = draw,
            depthRenderKey = depthKey,
            alphaCutoff = 0.5f,
            depthPipeline = depthPipeline,
            depthMaterialBinding = WrappedBinding(nativeHandle),
            depthJointPaletteBinding = null,
        )
        assertNotSame(first, third)
    }

    @Test
    fun kindOfAndSortKeyMatchBackendConventions() {
        assertEquals(ResolvedDrawCache.SINGLE, ResolvedDrawCache.kindOf(edges = false, instanced = false))
        assertEquals(ResolvedDrawCache.INSTANCED, ResolvedDrawCache.kindOf(edges = false, instanced = true))
        assertEquals(ResolvedDrawCache.EDGE, ResolvedDrawCache.kindOf(edges = true, instanced = false))
        assertEquals(ResolvedDrawCache.EDGE, ResolvedDrawCache.kindOf(edges = true, instanced = true))

        val request = RenderDrawCommand(
            mesh = object : Mesh {
                override val format = VertexFormat.PositionNormalColor
                override val sizeBytes = 0L
                override fun destroy() = Unit
            },
            material = object : Material {
                override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
                override fun destroy() = Unit
            },
            model = Mat4().translate(3f, 4f, 0f),
        )
        assertEquals(0f, request.resolvedDrawSortKey(transparent = false, cameraEye = Vec3f.ZERO))
        assertTrue(request.resolvedDrawSortKey(transparent = true, cameraEye = Vec3f.ZERO) > 0f)
    }

    private class WrappedBinding(val token: Any) : MaterialBinding

    private class MutablePreparedDraw(
        override var pipeline: PipelineHandle = object : PipelineHandle {},
        override var materialBinding: MaterialBinding = object : MaterialBinding {},
        override var vertexBuffer: BufferHandle? = object : BufferHandle {},
        override var indexBuffer: BufferHandle? = object : BufferHandle {},
        override var elementCount: Int = 36,
        override var transparent: Boolean = false,
        override var depthSortKey: Float = 0f,
        override var sortOrder: Int = 0,
        override var sortLayer: Int = 0,
        override var batchKey: Int = 7,
        override var instances: Int = 1,
        override var vertexFormat: VertexFormat? = VertexFormat.PositionNormalColor,
    ) : PreparedDraw
}
