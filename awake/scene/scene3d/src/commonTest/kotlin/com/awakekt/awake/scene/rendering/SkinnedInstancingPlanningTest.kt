/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering

import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math.ClipSpace
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.command.GpuDrawPreparationContext
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.command.GpuDrawRequest
import com.awakekt.awake.render.command.GpuPassInput
import com.awakekt.awake.render.command.GpuResolvedDraw
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.renderer.LineSegment
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.animation.ModularCharacterComponent
import com.awakekt.awake.scene.rendering.animation.SkinnedPose
import com.awakekt.awake.scene.rendering.camera.Camera
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies [RenderSystem3D] / [SceneRenderPlanner3D] forwards `GpuDrawPreparer.canInstanceSkinned`
 * through its internal `RejectionCountingPreparer` for both presented frames and offscreen
 * captures, folding separate posed skinned entities (untextured and textured
 * `PositionNormalColorUvSkin`, including [ModularCharacterComponent] slots) into one
 * skinned-instanced request.
 */
class SkinnedInstancingPlanningTest {

    @Test
    fun renderSystemForwardsCanInstanceSkinnedAndFoldsPosedEntities() {
        val world = worldWithThreeSkinnedActors(VertexFormat.PositionNormalColorSkin)
        val foldedRenderer = SkinnedProbeRenderer(allowSkinnedInstancing = true)
        val singleRenderer = SkinnedProbeRenderer(allowSkinnedInstancing = false)

        RenderSystem3D(foldedRenderer).update(world, delta = 0f)
        RenderSystem3D(singleRenderer).update(world, delta = 0f)

        assertTrue(foldedRenderer.queriedSkinnedInstancing, "canInstanceSkinned must reach the backend preparer")
        assertEquals(1, foldedRenderer.preparedRequests.size, "three identical skinned actors must fold into one draw")
        val batch = foldedRenderer.preparedRequests.single()
        assertEquals(3, batch.instanceModels?.size, "folded skinned draw must carry all three transforms")
        assertEquals(3, batch.instanceJointPalettes?.size, "folded skinned draw must carry all three joint palettes")

        // Negative control: when the backend declines skinned instancing, all three stay separate.
        assertEquals(3, singleRenderer.preparedRequests.size)
        assertTrue(singleRenderer.preparedRequests.all { it.instanceModels == null })
    }

    @Test
    fun renderSystemFoldsTexturedSkinnedAndModularCharactersIntoOneDrawPerSharedSlot() {
        val texturedWorld = worldWithThreeSkinnedActors(VertexFormat.PositionNormalColorUvSkin)
        val texturedRenderer = SkinnedProbeRenderer(
            allowSkinnedInstancing = true,
            supportedFormat = VertexFormat.PositionNormalColorUvSkin,
        )
        RenderSystem3D(texturedRenderer).update(texturedWorld, delta = 0f)
        assertEquals(1, texturedRenderer.preparedRequests.size, "three textured skinned meshes must fold into one draw")
        assertEquals(3, texturedRenderer.preparedRequests.single().instanceModels?.size)
        assertEquals(3, texturedRenderer.preparedRequests.single().instanceJointPalettes?.size)

        val modularWorld = worldWithModularTexturedCharacters(count = 4)
        val modularFolded = SkinnedProbeRenderer(
            allowSkinnedInstancing = true,
            supportedFormat = VertexFormat.PositionNormalColorUvSkin,
        )
        val modularSingle = SkinnedProbeRenderer(
            allowSkinnedInstancing = false,
            supportedFormat = VertexFormat.PositionNormalColorUvSkin,
        )
        RenderSystem3D(modularFolded).update(modularWorld, delta = 0f)
        RenderSystem3D(modularSingle).update(modularWorld, delta = 0f)

        assertEquals(1, modularFolded.preparedRequests.size, "four modular characters sharing a slot mesh must fold into one draw")
        assertEquals(4, modularFolded.preparedRequests.single().instanceModels?.size)
        assertEquals(4, modularFolded.preparedRequests.single().instanceJointPalettes?.size)
        assertEquals(4, modularSingle.preparedRequests.size, "without skinned instancing, four modular characters emit four draws")
    }

    @Test
    fun planCaptureForwardsCanInstanceSkinnedThroughCapturePreparer() {
        val world = worldWithThreeSkinnedActors(VertexFormat.PositionNormalColorSkin)
        val mainPreparer = SkinnedProbePreparer(allowSkinnedInstancing = false)
        val capturePreparer = SkinnedProbePreparer(allowSkinnedInstancing = true)
        val renderer = SkinnedProbeRenderer(
            allowSkinnedInstancing = false,
            explicitMain = mainPreparer,
            explicitCapture = capturePreparer,
        )
        val system = RenderSystem3D(renderer)

        system.planCapture(world, testCamera(), aspect = 1f)

        assertTrue(capturePreparer.queriedSkinnedInstancing, "capture preparer must receive canInstanceSkinned queries")
        assertEquals(1, capturePreparer.preparedRequests.size)
        assertEquals(3, capturePreparer.preparedRequests.single().instanceModels?.size)
        assertEquals(3, capturePreparer.preparedRequests.single().instanceJointPalettes?.size)
    }

    private fun worldWithThreeSkinnedActors(format: VertexFormat): World {
        val world = World()
        world.add(world.create(), testCamera())
        val mesh = skinnedMesh(format)
        val material = fakeMaterial()
        repeat(3) { index ->
            val entity = world.create()
            world.add(entity, Transform(worldMatrix = Mat4().translate(index * 2f, 0f, 0f)))
            world.add(entity, MeshRenderer(mesh, material, cullMode = CullMode.None))
            val palette = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f; it[12] = index.toFloat() }
            world.add(entity, SkinnedPose(palette))
        }
        return world
    }

    private fun worldWithModularTexturedCharacters(count: Int): World {
        val world = World()
        world.add(world.create(), testCamera())
        val skeleton = Skeleton(
            bones = listOf(Bone(Vec3f.ZERO, Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList())),
            roots = listOf(0),
        )
        val skin = Skin(joints = listOf(0), inverseBindMatrices = listOf(Mat4()))
        val bodyMesh = skinnedMesh(VertexFormat.PositionNormalColorUvSkin)
        val bodyMaterial = fakeMaterial()
        repeat(count) { index ->
            val entity = world.create()
            world.add(entity, Transform(worldMatrix = Mat4().translate(index * 2f, 0f, 0f)))
            val character = ModularCharacterComponent(skin = skin, skeleton = skeleton)
            character.equip("body", bodyMesh, bodyMaterial)
            world.add(entity, character)
            val palette = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f; it[13] = index * 0.25f }
            world.add(entity, SkinnedPose(palette))
        }
        return world
    }

    private fun testCamera() = Camera(
        Lens(
            eye = Vec3f(0f, 1f, 8f),
            center = Vec3f.ZERO,
            fovYRadians = 1f,
            near = 0.1f,
            far = 100f,
        ),
    )

    private fun skinnedMesh(format: VertexFormat): Mesh = object : Mesh {
        override val format = format
        override val sizeBytes = 0L
        override fun destroy() = Unit
    }

    private fun fakeMaterial(): Material = object : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }

    private class SkinnedProbePreparer(
        private val allowSkinnedInstancing: Boolean,
        private val supportedFormat: VertexFormat = VertexFormat.PositionNormalColorSkin,
    ) : GpuDrawPreparer {
        var queriedSkinnedInstancing = false
        val preparedRequests = mutableListOf<GpuDrawRequest>()

        override fun canInstanceSkinned(format: VertexFormat, cullMode: CullMode): Boolean {
            queriedSkinnedInstancing = true
            return allowSkinnedInstancing && format == supportedFormat && cullMode == CullMode.None
        }

        override fun prepare(
            request: GpuDrawRequest,
            sourceIndex: Int,
            context: GpuDrawPreparationContext,
        ): GpuResolvedDraw? {
            preparedRequests += request.copy(
                instanceModels = request.instanceModels?.toList(),
                instanceJointPalettes = request.instanceJointPalettes?.toList(),
            )
            return null
        }
    }

    private class SkinnedProbeRenderer(
        allowSkinnedInstancing: Boolean,
        supportedFormat: VertexFormat = VertexFormat.PositionNormalColorSkin,
        explicitMain: SkinnedProbePreparer = SkinnedProbePreparer(allowSkinnedInstancing, supportedFormat),
        explicitCapture: SkinnedProbePreparer = explicitMain,
    ) : Renderer,
        GpuDrawPreparationSource {
        override val gpuDrawPreparer: GpuDrawPreparer = explicitMain
        override val offscreenDrawPreparer: GpuDrawPreparer = explicitCapture
        val queriedSkinnedInstancing: Boolean get() = (gpuDrawPreparer as SkinnedProbePreparer).queriedSkinnedInstancing
        val preparedRequests: List<GpuDrawRequest> get() = (gpuDrawPreparer as SkinnedProbePreparer).preparedRequests

        override val clipSpace: ClipSpace = ClipSpace.Vulkan
        override var clearColor: Color = Color.Black
        override var wireframe: Boolean = false
        override fun createMesh(geometry: MeshGeometry): Mesh = error("unused")
        override fun createMaterial(
            texture: TextureAsset?,
            renderTarget: RenderTarget?,
            uniformFloatCount: Int,
            pbrTextures: PbrTextureSet?,
        ): Material = error("unused")
        override fun createRenderTarget(width: Int, height: Int): RenderTarget = error("unused")
        override fun draw(input: GpuPassInput) = Unit
        override suspend fun readPixels(target: RenderTarget): TextureAsset = error("unused")
        override fun drawUi(primitives: List<UiDrawPrimitive>, font: UiFont?) = Unit
        override fun drawDebugLines(lines: List<LineSegment>) = Unit
        override fun destroy() = Unit
    }
}
