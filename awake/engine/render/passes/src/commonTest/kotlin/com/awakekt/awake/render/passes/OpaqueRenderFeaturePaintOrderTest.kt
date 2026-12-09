/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.CommandRecorder
import com.awakekt.awake.render.command.GpuEnvironmentState
import com.awakekt.awake.render.command.GpuResolvedDraw
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.command.PreparedDraw
import com.awakekt.awake.render.pipeline.BindingSemantic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpaqueRenderFeaturePaintOrderTest {
    private class NamedPipeline(val label: String) : PipelineHandle

    private class RecordingCommandRecorder(private val events: MutableList<String>) : CommandRecorder {
        override fun bindPipeline(pipeline: PipelineHandle) {
            events += "pipeline:${(pipeline as NamedPipeline).label}"
        }

        override fun bindMaterial(semantic: BindingSemantic, binding: MaterialBinding) = Unit
        override fun bindVertexBuffer(binding: Int, buffer: BufferHandle) = Unit
        override fun bindIndexBuffer(buffer: BufferHandle) = Unit
        override fun setScissor(x: Int, y: Int, width: Int, height: Int) = Unit
        override fun draw(vertexCount: Int, instanceCount: Int) {
            events += "draw:$vertexCount"
        }

        override fun drawIndexed(indexCount: Int, instanceCount: Int) {
            events += "drawIndexed:$indexCount"
        }
    }

    private fun markerFeature(
        label: String,
        events: MutableList<String>,
        readsDepth: Boolean = false,
        writesDepth: Boolean = false,
    ) = object : RenderFeature<RenderFrameContext> {
        override val pass = RenderPassSlot.Scene
        override fun needsSceneDepth(environment: GpuEnvironmentState): Boolean = readsDepth
        override fun writesSceneDepth(environment: GpuEnvironmentState): Boolean = writesDepth
        override fun recordCommands(context: RenderFrameContext) {
            events += "feature:$label"
        }

        override fun destroy() = Unit
    }

    private fun noLines() = object : LinePass<RenderFrameContext> {
        override fun writeMvp(frameIndex: Int, mvp: FloatArray) = Unit
        override fun lineDraw(context: RenderFrameContext): PreparedDraw? = null
        override fun destroy() = Unit
    }

    private fun draw(pipeline: PipelineHandle): PreparedDraw = GpuResolvedDraw(
        pipeline = pipeline,
        materialBinding = object : MaterialBinding {},
        vertexBuffer = object : BufferHandle {},
        indexBuffer = null,
        elementCount = 3,
    )

    @Test
    fun recordsOpaqueMeshesBeforeTerrainThenAfterOpaqueSkyThenBeforeTransparentThenTransparent() {
        val events = mutableListOf<String>()
        val opaquePipeline = NamedPipeline("opaque")
        val transparentPipeline = NamedPipeline("transparent")
        val feature = OpaqueRenderFeature<RenderFrameContext>(
            lines = noLines(),
            beforeTransparent = listOf(markerFeature("water", events)),
            opaqueGeometry = listOf(markerFeature("terrain", events)),
            afterOpaque = listOf(markerFeature("sky", events)),
        )
        val context = object : RenderFrameContext {
            override val frameIndex = 0
            override val groupedDrawCalls = mapOf(opaquePipeline to listOf(draw(opaquePipeline)))
            override val transparentDrawCalls = listOf(draw(transparentPipeline))
            override val primaryPipeline = opaquePipeline
            override val viewProjection = Mat4()
            override val cameraEye = Vec3f.ZERO
            override val surfaceWidth = 64
            override val surfaceHeight = 64
            override val recorder = RecordingCommandRecorder(events)
        }

        feature.recordCommands(context)

        assertEquals(
            listOf(
                "pipeline:opaque",
                "draw:3",
                "feature:terrain",
                "feature:sky",
                "feature:water",
                "pipeline:transparent",
                "draw:3",
            ),
            events,
        )
    }

    @Test
    fun splitScenePhasesPreserveExactOrderAcrossBarrier() {
        val events = mutableListOf<String>()
        val opaquePipeline = NamedPipeline("opaque")
        val transparentPipeline = NamedPipeline("transparent")
        val features: List<RenderFeature<RenderFrameContext>> = listOf(
            markerFeature("backdrop", events),
            OpaqueRenderFeature(
                lines = noLines(),
                beforeTransparent = listOf(markerFeature("water", events, readsDepth = true)),
                opaqueGeometry = listOf(markerFeature("terrain", events, writesDepth = true)),
                afterOpaque = listOf(markerFeature("sky", events)),
            ),
            markerFeature("fog", events, readsDepth = true),
        )
        val context = object : RenderFrameContext {
            override val frameIndex = 0
            override val groupedDrawCalls = mapOf(opaquePipeline to listOf(draw(opaquePipeline)))
            override val transparentDrawCalls = listOf(draw(transparentPipeline))
            override val primaryPipeline = opaquePipeline
            override val viewProjection = Mat4()
            override val cameraEye = Vec3f.ZERO
            override val surfaceWidth = 64
            override val surfaceHeight = 64
            override val recorder = RecordingCommandRecorder(events)
        }

        assertTrue(canSplitSceneForMainDepthReuse(features, GpuEnvironmentState.Default))
        recordSceneOpaquePhase(features, context)
        events += "---split---"
        recordScenePostOpaquePhase(features, context)

        assertEquals(
            listOf(
                "feature:backdrop",
                "pipeline:opaque",
                "draw:3",
                "feature:terrain",
                "feature:sky",
                "---split---",
                "feature:water",
                "pipeline:transparent",
                "draw:3",
                "feature:fog",
            ),
            events,
        )
    }

    @Test
    fun canSplitRejectsIdlePreSplitReadersAndPostSplitDepthWriters() {
        val events = mutableListOf<String>()
        val env = GpuEnvironmentState.Default

        val noReader = listOf<RenderFeature<RenderFrameContext>>(
            OpaqueRenderFeature(noLines()),
            markerFeature("overlay", events),
        )
        assertFalse(canSplitSceneForMainDepthReuse(noReader, env))

        val preSplitReader = listOf<RenderFeature<RenderFrameContext>>(
            markerFeature("early-reader", events, readsDepth = true),
            OpaqueRenderFeature(noLines()),
            markerFeature("fog", events, readsDepth = true),
        )
        assertFalse(canSplitSceneForMainDepthReuse(preSplitReader, env))

        val opaqueGeometryReader = listOf<RenderFeature<RenderFrameContext>>(
            OpaqueRenderFeature(
                lines = noLines(),
                opaqueGeometry = listOf(markerFeature("terrain-reader", events, readsDepth = true)),
                beforeTransparent = listOf(markerFeature("water", events, readsDepth = true)),
            ),
        )
        assertFalse(canSplitSceneForMainDepthReuse(opaqueGeometryReader, env))

        val postSplitWriter = listOf<RenderFeature<RenderFrameContext>>(
            OpaqueRenderFeature(
                lines = noLines(),
                beforeTransparent = listOf(markerFeature("water-writer", events, readsDepth = true, writesDepth = true)),
            ),
        )
        assertFalse(canSplitSceneForMainDepthReuse(postSplitWriter, env))

        val afterGeometryWriter = listOf<RenderFeature<RenderFrameContext>>(
            OpaqueRenderFeature(noLines()),
            markerFeature("fog", events, readsDepth = true),
            markerFeature("depth-writer", events, writesDepth = true),
        )
        assertFalse(canSplitSceneForMainDepthReuse(afterGeometryWriter, env))
    }
}
