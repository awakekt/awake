/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.BufferHandle
import com.awakekt.awake.render.command.GpuDrawPreparationContext
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuDrawRequest
import com.awakekt.awake.render.command.GpuResolvedDraw
import com.awakekt.awake.render.command.MaterialBinding
import com.awakekt.awake.render.command.PipelineHandle
import com.awakekt.awake.render.imagepass.ImagePassChain
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.uniforms.EnvironmentUniforms
import com.awakekt.awake.render.passes.uniforms.SceneLight
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies [ShadowCasterFolding] folds opaque depth casters across distinct materials while
 * keeping alpha-tested (`AlphaMode.Masked`), different-cull-mode, and differently animated casters
 * separate.
 */
class ShadowCasterFoldingTest {

    @Test
    fun opaqueCastersWithDifferentMaterialsFoldIntoOneShadowDraw() {
        val mesh = meshOf(VertexFormat.PositionNormalColorUv)
        val draws = listOf(
            RenderDrawCommand(mesh, material(), model = at(-0.4f), worldBounds = boxAt(-0.4f)),
            RenderDrawCommand(mesh, material(), model = at(0f), worldBounds = boxAt(0f)),
            RenderDrawCommand(mesh, material(), model = at(0.4f), worldBounds = boxAt(0.4f)),
        )
        val preparer = RecordingPreparer()

        val input = compileWithShadows(draws, preparer)

        assertEquals(3, input.resolvedOpaqueDraws.size, "distinct materials still draw separately in the colour pass")
        val shadowDraws = input.prePasses.single().resolvedDraws
        assertEquals(1, shadowDraws.size, "opaque depth casters sharing one mesh fold across materials into one draw")
        val foldedRequest = preparer.requestFor(shadowDraws.single())
        assertTrue(foldedRequest.shadowsOnly)
        assertEquals(3, foldedRequest.instanceModels?.size)
    }

    @Test
    fun maskedCastersWithDifferentMaterialsStayApart() {
        val mesh = meshOf(VertexFormat.PositionNormalColorUv)
        val draws = listOf(
            RenderDrawCommand(mesh, material(), model = at(-0.3f), alphaMode = AlphaMode.Masked, worldBounds = boxAt(-0.3f)),
            RenderDrawCommand(mesh, material(), model = at(0.3f), alphaMode = AlphaMode.Masked, worldBounds = boxAt(0.3f)),
        )
        val preparer = RecordingPreparer()

        val input = compileWithShadows(draws, preparer)

        val shadowDraws = input.prePasses.single().resolvedDraws
        assertEquals(2, shadowDraws.size, "masked cutout casters sample their own material alpha and must never fold across materials")
        assertTrue(shadowDraws.all { preparer.requestFor(it).instanceModels == null })
    }

    @Test
    fun opaqueCastersWithDifferentCullModeOrVertexAnimationStayApart() {
        val mesh = meshOf(VertexFormat.PositionNormalColor)
        val draws = listOf(
            RenderDrawCommand(mesh, material(), model = at(-0.4f), cullMode = CullMode.None, worldBounds = boxAt(-0.4f)),
            RenderDrawCommand(mesh, material(), model = at(0f), cullMode = CullMode.Back, worldBounds = boxAt(0f)),
            RenderDrawCommand(mesh, material(), model = at(0.4f), cullMode = CullMode.None, vertexAnimation = Vec3f(0.2f, 1f, 2f), worldBounds = boxAt(0.4f)),
        )
        val preparer = RecordingPreparer()

        val input = compileWithShadows(draws, preparer)

        assertEquals(3, input.prePasses.single().resolvedDraws.size)
    }

    @Test
    fun opaqueMaterialAgnosticShadowGroupKeepsStableOrderWhenFirstMaterialChanges() {
        val meshA = meshOf(VertexFormat.PositionNormalColor)
        val meshB = meshOf(VertexFormat.PositionNormalColor)
        val matA1 = material()
        val matA2 = material()
        val matA3 = material()
        val matB1 = material()
        val matB2 = material()
        val scratch = ScenePassScratch()
        val preparer = RecordingPreparer()

        val frame1 = compileWithShadows(
            listOf(
                RenderDrawCommand(meshA, matA1, model = at(-0.6f), worldBounds = boxAt(-0.6f)),
                RenderDrawCommand(meshA, matA2, model = at(-0.2f), worldBounds = boxAt(-0.2f)),
                RenderDrawCommand(meshB, matB1, model = at(0.2f), worldBounds = boxAt(0.2f)),
                RenderDrawCommand(meshB, matB2, model = at(0.6f), worldBounds = boxAt(0.6f)),
            ),
            preparer,
            scratch,
        )
        assertEquals(listOf(meshA, meshB), frame1.prePasses.single().resolvedDraws.map { preparer.requestFor(it).mesh })

        // First member of meshA changes material (matA1 leaves, matA3 enters): meshA keeps its place ahead of meshB.
        val frame2 = compileWithShadows(
            listOf(
                RenderDrawCommand(meshB, matB1, model = at(0.2f), worldBounds = boxAt(0.2f)),
                RenderDrawCommand(meshB, matB2, model = at(0.6f), worldBounds = boxAt(0.6f)),
                RenderDrawCommand(meshA, matA2, model = at(-0.2f), worldBounds = boxAt(-0.2f)),
                RenderDrawCommand(meshA, matA3, model = at(-0.5f), worldBounds = boxAt(-0.5f)),
            ),
            preparer,
            scratch,
        )
        assertEquals(listOf(meshA, meshB), frame2.prePasses.single().resolvedDraws.map { preparer.requestFor(it).mesh })
    }

    private fun compileWithShadows(
        draws: List<RenderDrawCommand>,
        preparer: RecordingPreparer,
        scratch: ScenePassScratch = ScenePassScratch(),
    ) = ScenePassCompiler.compile(
        lens = Lens(eye = Vec3f(0f, 2f, 10f), center = Vec3f.ZERO, fovYRadians = 1f, near = 0.1f, far = 100f),
        drawCalls = draws,
        light = SceneLight(
            direction = Vec3f(0f, -1f, 0f),
            color = Vec3f(1f, 1f, 1f),
            viewProjection = Mat4().apply { identity() },
        ),
        environment = EnvironmentUniforms.Default,
        clipSpace = ClipSpace.Vulkan,
        aspect = 1f,
        viewport = null,
        drawPreparer = preparer,
        maskLayers = emptyList(),
        postPassChain = ImagePassChain.Empty,
        drawStats = null,
        scratch = scratch,
    )

    private fun at(x: Float) = Mat4().translate(x, 0f, 0f)

    private fun boxAt(x: Float) = Aabb(Vec3f(x - 0.1f, -0.1f, -0.1f), Vec3f(x + 0.1f, 0.1f, 0.1f))

    private fun meshOf(format: VertexFormat) = object : Mesh {
        override val format = format
        override val sizeBytes = 0L
        override fun destroy() = Unit
    }

    private fun material() = object : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }

    private class RecordingPreparer : GpuDrawPreparer {
        private val byDraw = mutableMapOf<GpuResolvedDraw, GpuDrawRequest>()

        override fun canInstance(format: VertexFormat): Boolean = true
        override fun canInstance(format: VertexFormat, cullMode: CullMode): Boolean = true

        override fun prepare(
            request: GpuDrawRequest,
            sourceIndex: Int,
            context: GpuDrawPreparationContext,
        ): GpuResolvedDraw {
            val draw = GpuResolvedDraw(
                pipeline = object : PipelineHandle {},
                materialBinding = object : MaterialBinding {},
                vertexBuffer = object : BufferHandle {},
                indexBuffer = null,
                elementCount = 3,
                instances = request.instanceModels?.size ?: 1,
            )
            byDraw[draw] = request.copy(instanceModels = request.instanceModels?.toList())
            return draw
        }

        fun requestFor(draw: GpuResolvedDraw): GpuDrawRequest = byDraw.getValue(draw)
    }
}
