/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.passes

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.render.command.SkinnedPaletteMetadata
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.material.PbrChannelMask
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.uniforms.MaterialUniformLayouts
import com.awakekt.awake.render.passes.uniforms.TexturedBlend
import com.awakekt.awake.render.passes.uniforms.drawBlockFloats
import com.awakekt.awake.render.passes.uniforms.pbrMaterialFloats
import com.awakekt.awake.render.passes.uniforms.planDrawBlockFloats
import com.awakekt.awake.render.passes.uniforms.skinnedMaterialFloats
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.pipeline.DepthCasterKind
import com.awakekt.awake.render.pipeline.DepthRenderKey
import com.awakekt.awake.render.pipeline.InstancedDrawKind
import com.awakekt.awake.render.pipeline.depthRenderKey
import com.awakekt.awake.render.pipeline.usesSolidOpaquePipeline
import com.awakekt.awake.render.renderer.UniformFields
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinnedInstanceBatchingTest {
    private val skinnedMesh = fakeMesh(VertexFormat.PositionNormalColorSkin)
    private val texturedSkinnedMesh = fakeMesh(VertexFormat.PositionNormalColorUvSkin)
    private val material = fakeMaterial()

    private val noPlain: (VertexFormat, CullMode) -> Boolean = { _, _ -> false }
    private val allowSkinned: (VertexFormat, CullMode) -> Boolean = { format, cullMode ->
        format == VertexFormat.PositionNormalColorSkin && cullMode == CullMode.None
    }
    private val allowTexturedSkinned: (VertexFormat, CullMode) -> Boolean = { format, cullMode ->
        format == VertexFormat.PositionNormalColorUvSkin && cullMode == CullMode.None
    }

    @Test
    fun foldsMatchingBarePaletteSkinnedDrawsIntoOneBatch() {
        val poses = List(4) { i -> palette(i * 0.5f) }
        val draws = List(4) { i ->
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                model = Mat4().translate(i * 2f, 0f, 0f),
                extraUniformFloats = poses[i],
                worldBounds = Aabb(Vec3f(i * 2f - 1f, -1f, -1f), Vec3f(i * 2f + 1f, 1f, 1f)),
            )
        }

        val batched = batchInstances(draws, noPlain, allowSkinned)

        assertEquals(1, batched.size)
        val combined = batched[0]
        assertEquals(4, combined.instanceModels?.size)
        assertEquals(4, combined.instanceJointPalettes?.size)
        assertNull(combined.instanceColors, "untinted bare palettes should omit per-instance tint stream")
        assertEquals(0, combined.extraUniformFloats.size)
        for (i in 0 until 4) {
            assertTrue(poses[i].contentEquals(combined.instanceJointPalettes!![i]), "pose $i must match")
        }
        assertEquals(Aabb(Vec3f(-1f, -1f, -1f), Vec3f(7f, 1f, 1f)), combined.worldBounds)
    }

    @Test
    fun foldsSkinnedMaterialLayoutDrawsWithPerInstanceTintsAndSharedPbrFactors() {
        val red = Color(1f, 0.2f, 0.1f, 0.5f)
        val blue = Color(0.1f, 0.3f, 1f, 1f)
        val draws = listOf(
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                model = Mat4().translate(-1f, 0f, 0f),
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(-0.5f),
                    baseColorFactor = red,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.25f,
                    roughness = 0.75f,
                ),
            ),
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                model = Mat4().translate(1f, 0f, 0f),
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(0.5f),
                    baseColorFactor = blue,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.25f,
                    roughness = 0.75f,
                ),
            ),
        )

        val batched = batchInstances(draws, noPlain, allowSkinned)

        assertEquals(1, batched.size)
        val combined = batched[0]
        assertEquals(2, combined.instanceModels?.size)
        assertEquals(2, combined.instanceJointPalettes?.size)
        assertEquals(SkinnedInstanceFold.PALETTE_FLOATS, combined.instanceJointPalettes!![0].size)
        assertEquals(SkinnedInstanceFold.PALETTE_FLOATS, combined.instanceJointPalettes!![1].size)
        assertEquals(-0.5f, combined.instanceJointPalettes!![0][16 + 13])
        assertEquals(0.5f, combined.instanceJointPalettes!![1][16 + 13])
        val colors = assertNotNull(combined.instanceColors)
        assertEquals(listOf(Vec4(red.r, red.g, red.b, red.a), Vec4(blue.r, blue.g, blue.b, blue.a)), colors)
        assertEquals(4, combined.extraUniformFloats.size)
        assertEquals(0.25f, combined.extraUniformFloats[0])
        assertEquals(0.75f, combined.extraUniformFloats[1])
    }

    @Test
    fun foldsTexturedSkinnedDrawsAndPacksFoldedPbrTexturedDrawBlock() {
        val red = Color(1f, 0.2f, 0.1f, 1f)
        val blue = Color(0.1f, 0.3f, 1f, 1f)
        val draws = listOf(
            RenderDrawCommand(
                mesh = texturedSkinnedMesh,
                material = material,
                model = Mat4().translate(-1f, 0f, 0f),
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(-0.5f),
                    baseColorFactor = red,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.3f,
                    roughness = 0.65f,
                ),
            ),
            RenderDrawCommand(
                mesh = texturedSkinnedMesh,
                material = material,
                model = Mat4().translate(1f, 0f, 0f),
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(0.5f),
                    baseColorFactor = blue,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.3f,
                    roughness = 0.65f,
                ),
            ),
        )

        val batched = batchInstances(draws, noPlain, allowTexturedSkinned)
        assertEquals(1, batched.size)
        val combined = batched[0]
        assertEquals(MaterialUniformLayouts.PbrTexturedDraw.total, combined.planDrawBlockFloats(1096, InstancedDrawKind.Skinned))

        val pbrAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.PbrFactors)
        val baseColorAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.BaseColorFactor)
        val packed = combined.drawBlockFloats(
            MaterialUniformLayouts.PbrTexturedDraw.total,
            alphaToCoverageEnabled = false,
            instancedKind = InstancedDrawKind.Skinned,
        )
        assertEquals(0.3f, packed[pbrAt])
        assertEquals(0.65f, packed[pbrAt + 1])
        assertEquals(1f, packed[baseColorAt])
        assertEquals(1f, packed[baseColorAt + 3])
    }

    @Test
    fun packsBareAndExplicitPbrMaterialFloatsForTexturedSkinnedInstancing() {
        val pbrAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.PbrFactors)
        val baseColorAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.BaseColorFactor)

        // Bare-palette textured skinned-instanced draws match single-draw skinnedDrawBlockFloats roughness (1.0f).
        val bare = RenderDrawCommand(
            mesh = texturedSkinnedMesh,
            material = material,
            instanceModels = listOf(Mat4()),
            instanceJointPalettes = listOf(palette(0f)),
        )
        val barePacked = bare.drawBlockFloats(
            MaterialUniformLayouts.PbrTexturedDraw.total,
            alphaToCoverageEnabled = false,
            instancedKind = InstancedDrawKind.Skinned,
        )
        assertEquals(0f, barePacked[pbrAt])
        assertEquals(1f, barePacked[pbrAt + 1])

        // Explicit full pbrMaterialFloats payloads pass through unchanged (including alphaCutoff and baseColorFactor).
        val masked = RenderDrawCommand(
            mesh = texturedSkinnedMesh,
            material = material,
            alphaMode = AlphaMode.Masked,
            alphaCutoff = 0.45f,
            extraUniformFloats = pbrMaterialFloats(
                metallic = 0.8f,
                roughness = 0.2f,
                baseColorFactor = Color(0.5f, 0.6f, 0.7f, 0.9f),
                emissiveFactor = Color(0f, 0f, 0f, 0f),
            ),
            instanceModels = listOf(Mat4()),
            instanceJointPalettes = listOf(palette(0f)),
        )
        val maskedPacked = masked.drawBlockFloats(
            MaterialUniformLayouts.PbrTexturedDraw.total,
            alphaToCoverageEnabled = false,
            instancedKind = InstancedDrawKind.Skinned,
        )
        assertEquals(0.8f, maskedPacked[pbrAt])
        assertEquals(0.2f, maskedPacked[pbrAt + 1])
        assertEquals(0.45f, maskedPacked[pbrAt + 2])
        assertEquals(0.5f, maskedPacked[baseColorAt])
        assertEquals(0.9f, maskedPacked[baseColorAt + 3])
    }

    @Test
    fun loneSkinnedDrawRemainsSingle() {
        val single = RenderDrawCommand(
            mesh = skinnedMesh,
            material = material,
            model = Mat4().translate(3f, 0f, 0f),
            extraUniformFloats = palette(0.25f),
        )

        val batched = batchInstances(listOf(single), noPlain, allowSkinned)

        assertEquals(1, batched.size)
        assertNull(batched[0].instanceModels)
        assertNull(batched[0].instanceJointPalettes)
    }

    @Test
    fun keepsUnlitEmissiveMaskedTransparentAndEmptySkinnedDrawsSeparate() {
        val unlit = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(it.toFloat()),
                    baseColorFactor = Color.White,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    unlit = true,
                ),
            )
        }
        val emissive = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(it.toFloat()),
                    baseColorFactor = Color.White,
                    emissiveFactor = Color(1f, 0f, 0f, 0f),
                ),
            )
        }
        val masked = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                alphaMode = AlphaMode.Masked,
                extraUniformFloats = palette(it.toFloat()),
            )
        }
        val emptyExtras = List(2) {
            RenderDrawCommand(mesh = skinnedMesh, material = material, extraUniformFloats = FloatArray(0))
        }

        assertEquals(2, batchInstances(unlit, noPlain, allowSkinned).size)
        assertEquals(2, batchInstances(emissive, noPlain, allowSkinned).size)
        assertEquals(2, batchInstances(masked, noPlain, allowSkinned).size)
        assertEquals(2, batchInstances(emptyExtras, noPlain, allowSkinned).size)
    }

    @Test
    fun splitsSkinnedDrawsByMetallicRoughnessAndFadeOpacity() {
        val metalA = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(it.toFloat()),
                    baseColorFactor = Color.White,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.1f,
                    roughness = 0.5f,
                ),
            )
        }
        val metalB = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                extraUniformFloats = skinnedMaterialFloats(
                    palette = palette(it.toFloat()),
                    baseColorFactor = Color.White,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                    metallic = 0.9f,
                    roughness = 0.5f,
                ),
            )
        }
        val faded = List(2) {
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                extraUniformFloats = palette(it.toFloat()),
            ).apply { fadeOpacity = 0.5f }
        }

        val batched = batchInstances(metalA + metalB + faded, noPlain, allowSkinned)

        assertEquals(3, batched.size)
        assertTrue(batched.all { it.instanceModels?.size == 2 && it.instanceJointPalettes?.size == 2 })
    }

    @Test
    fun chunksLargeSkinnedGroupAtMaxSkinnedBatchedInstances() {
        val count = MAX_SKINNED_BATCHED_INSTANCES + 44
        val draws = List(count) { i ->
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                model = Mat4().translate(i.toFloat(), 0f, 0f),
                extraUniformFloats = palette(i * 0.01f),
            )
        }

        val batched = batchInstances(draws, noPlain, allowSkinned)

        assertEquals(2, batched.size)
        assertEquals(MAX_SKINNED_BATCHED_INSTANCES, batched[0].instanceModels?.size)
        assertEquals(MAX_SKINNED_BATCHED_INSTANCES, batched[0].instanceJointPalettes?.size)
        assertEquals(44, batched[1].instanceModels?.size)
        assertEquals(44, batched[1].instanceJointPalettes?.size)
    }

    @Test
    fun diagnosisAgreesWithAutomaticSkinnedBatching() {
        val draws = List(5) { i ->
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                model = Mat4().translate(i.toFloat(), 0f, 0f),
                extraUniformFloats = palette(i * 0.1f),
            )
        }

        val foldedStats = SceneDrawStats().also {
            diagnoseInstanceFolds(draws, noPlain, it, canInstanceSkinned = allowSkinned)
        }
        assertEquals(1, foldedStats.foldedDraws)
        assertEquals(5, foldedStats.foldedCopies)
        assertEquals(0, foldedStats.totalMisses)

        val uncapableStats = SceneDrawStats().also {
            diagnoseInstanceFolds(draws, noPlain, it)
        }
        assertEquals(0, uncapableStats.foldedDraws)
        assertEquals(5, uncapableStats.misses(InstanceFoldMiss.SkinnedNotInstanced))
    }

    @Test
    fun sourceJointPaletteAvoidsCopyAndPropagatesRevisionsAcrossChunks() {
        val count = MAX_SKINNED_BATCHED_INSTANCES + 3
        val compactPalettes = List(count) { i -> palette(i * 0.05f) }
        val draws = List(count) { i ->
            RenderDrawCommand(
                mesh = texturedSkinnedMesh,
                material = material,
                model = Mat4().translate(i.toFloat(), 0f, 0f),
                extraUniformFloats = skinnedMaterialFloats(
                    palette = compactPalettes[i],
                    baseColorFactor = Color.White,
                    emissiveFactor = Color(0f, 0f, 0f, 0f),
                ),
            ).also { cmd ->
                cmd.skinnedPaletteMetadata = SkinnedPaletteMetadata(
                    paletteRevision = 100L + i,
                    sourceJointPalette = compactPalettes[i],
                )
            }
        }

        val batched = batchInstances(draws, noPlain, allowTexturedSkinned)
        assertEquals(2, batched.size)
        val firstChunk = batched[0]
        val secondChunk = batched[1]
        assertTrue(
            firstChunk.instanceJointPalettes!![0] === compactPalettes[0],
            "must reference compact sourceJointPalette directly without 4 KB copy",
        )
        assertTrue(
            secondChunk.instanceJointPalettes!![0] === compactPalettes[MAX_SKINNED_BATCHED_INSTANCES],
            "second chunk must also reference compact sourceJointPalette directly",
        )
        val firstMeta = assertNotNull(firstChunk.skinnedPaletteMetadata)
        val secondMeta = assertNotNull(secondChunk.skinnedPaletteMetadata)
        assertEquals(0, firstMeta.instanceRevisionOffset)
        assertEquals(MAX_SKINNED_BATCHED_INSTANCES, secondMeta.instanceRevisionOffset)
        assertEquals(100L, firstMeta.instanceRevisions!![0])
        assertEquals(100L + MAX_SKINNED_BATCHED_INSTANCES, secondMeta.instanceRevisions!![secondMeta.instanceRevisionOffset])
    }

    @Test
    fun foldsUnlitOpaqueTexturedSkinnedDrawsAndPreservesSolidOpaqueAndChannelMask() {
        val albedoOnlyMaterial = fakeMaterial(channelMask = PbrChannelMask.NONE)
        val pbrAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.PbrFactors)
        val unlitOpaque = List(3) { i ->
            texturedDraw(
                material = albedoOnlyMaterial,
                x = i.toFloat(),
                poseOffset = i * 0.2f,
                unlit = true,
                metallic = 0.15f,
                roughness = 0.8f,
            )
        }
        val batched = batchInstances(unlitOpaque, noPlain, allowTexturedSkinned)
        assertEquals(1, batched.size)
        val draw = batched[0]
        assertEquals(3, draw.instanceModels?.size)
        assertEquals(1f, draw.extraUniformFloats[3])
        assertTrue(draw.usesSolidOpaquePipeline(), "unlit opaque skinned batch must keep discard-free solidOpaque Early-Z")
        assertEquals(DepthRenderKey(DepthCasterKind.SkinnedInstanced, AlphaMode.Opaque), draw.depthRenderKey())

        val packed = draw.drawBlockFloats(
            MaterialUniformLayouts.PbrTexturedDraw.total,
            alphaToCoverageEnabled = false,
            instancedKind = InstancedDrawKind.Skinned,
        )
        assertEquals(0.15f, packed[pbrAt])
        assertEquals(0.8f, packed[pbrAt + 1])
        assertEquals(0f, packed[pbrAt + 2])
        assertEquals(PbrChannelMask.encode(TexturedBlend.Unlit.code, PbrChannelMask.NONE), packed[pbrAt + 3])
    }

    @Test
    fun foldsUnlitMaskedTexturedSkinnedDrawsWithAlphaCutoffAndMaskedDepthKey() {
        val pbrAt = MaterialUniformLayouts.PbrTexturedDraw.offsetOf(UniformFields.PbrFactors)
        val unlitMasked = List(3) { i ->
            texturedDraw(
                x = i.toFloat(),
                poseOffset = i * 0.2f,
                unlit = true,
                alphaMode = AlphaMode.Masked,
                alphaCutoff = 0.5f,
            )
        }
        val batched = batchInstances(unlitMasked, noPlain, allowTexturedSkinned)
        assertEquals(1, batched.size)
        val draw = batched[0]
        assertEquals(3, draw.instanceModels?.size)
        assertEquals(AlphaMode.Masked, draw.alphaMode)
        assertEquals(0.5f, draw.alphaCutoff)
        assertEquals(1f, draw.extraUniformFloats[3])
        assertFalse(draw.usesSolidOpaquePipeline(), "masked skinned batch must route to alpha-tested pipeline")
        assertEquals(DepthRenderKey(DepthCasterKind.SkinnedInstanced, AlphaMode.Masked), draw.depthRenderKey())

        val packed = draw.drawBlockFloats(
            MaterialUniformLayouts.PbrTexturedDraw.total,
            alphaToCoverageEnabled = false,
            instancedKind = InstancedDrawKind.Skinned,
        )
        assertEquals(0.5f, packed[pbrAt + 2])
        assertEquals(PbrChannelMask.encode(TexturedBlend.Unlit.code, PbrChannelMask.ALL), packed[pbrAt + 3])

        val stats = SceneDrawStats().also {
            diagnoseInstanceFolds(unlitMasked, noPlain, it, canInstanceSkinned = allowTexturedSkinned)
        }
        assertEquals(1, stats.foldedDraws)
        assertEquals(3, stats.foldedCopies)
        assertEquals(0, stats.totalMisses)
    }

    @Test
    fun separatesLitFromUnlitOpaqueFromMaskedAndDistinctAlphaCutoffs() {
        val litOpaque = List(2) { i -> texturedDraw(x = i.toFloat(), poseOffset = i * 0.1f, unlit = false) }
        val unlitOpaque = List(2) { i -> texturedDraw(x = i.toFloat(), poseOffset = i * 0.1f, unlit = true) }
        val litMaskedHalf = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i * 0.1f, unlit = false, alphaMode = AlphaMode.Masked, alphaCutoff = 0.5f)
        }
        val unlitMaskedHalf = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i * 0.1f, unlit = true, alphaMode = AlphaMode.Masked, alphaCutoff = 0.5f)
        }
        val unlitMaskedHigh = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i * 0.1f, unlit = true, alphaMode = AlphaMode.Masked, alphaCutoff = 0.75f)
        }

        assertEquals(SkinnedInstanceFold.hash(litOpaque[0]), SkinnedInstanceFold.hash(litOpaque[1]))
        assertEquals(SkinnedInstanceFold.hash(unlitMaskedHalf[0]), SkinnedInstanceFold.hash(unlitMaskedHalf[1]))
        assertFalse(SkinnedInstanceFold.alike(litOpaque[0], unlitOpaque[0]))
        assertFalse(SkinnedInstanceFold.alike(unlitOpaque[0], unlitMaskedHalf[0]))
        assertFalse(SkinnedInstanceFold.alike(unlitMaskedHalf[0], unlitMaskedHigh[0]))

        val combined = litOpaque + unlitOpaque + litMaskedHalf + unlitMaskedHalf + unlitMaskedHigh
        val batched = batchInstances(combined, noPlain, allowTexturedSkinned)

        assertEquals(5, batched.size)
        assertTrue(batched.all { it.instanceModels?.size == 2 && it.instanceJointPalettes?.size == 2 })
    }

    @Test
    fun keepsTransparentEmissiveReflectiveTexturedAndUnlitMaskedUntexturedDrawsSingle() {
        val transparentOpaque = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i.toFloat(), unlit = true).copy(transparent = true)
        }
        val transparentMasked = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i.toFloat(), unlit = true, alphaMode = AlphaMode.Masked, alphaCutoff = 0.5f)
                .copy(transparent = true)
        }
        val emissive = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i.toFloat(), unlit = true, emissive = Color(0.5f, 0f, 0f, 0f))
        }
        val reflective = List(2) { i ->
            texturedDraw(x = i.toFloat(), poseOffset = i.toFloat(), unlit = true, reflectance = 0.5f)
        }
        val unlitUntextured = List(2) { i ->
            texturedDraw(mesh = skinnedMesh, x = i.toFloat(), poseOffset = i.toFloat(), unlit = true)
        }
        val maskedUntextured = List(2) { i ->
            RenderDrawCommand(
                mesh = skinnedMesh,
                material = material,
                alphaMode = AlphaMode.Masked,
                alphaCutoff = 0.5f,
                extraUniformFloats = palette(i.toFloat()),
            )
        }

        assertEquals(2, batchInstances(transparentOpaque, noPlain, allowTexturedSkinned).size)
        assertEquals(2, batchInstances(transparentMasked, noPlain, allowTexturedSkinned).size)
        assertEquals(2, batchInstances(emissive, noPlain, allowTexturedSkinned).size)
        assertEquals(2, batchInstances(reflective, noPlain, allowTexturedSkinned).size)
        assertEquals(2, batchInstances(unlitUntextured, noPlain, allowSkinned).size)
        assertEquals(2, batchInstances(maskedUntextured, noPlain, allowSkinned).size)
    }

    private fun texturedDraw(
        mesh: Mesh = texturedSkinnedMesh,
        material: Material = this.material,
        x: Float,
        poseOffset: Float,
        unlit: Boolean = false,
        alphaMode: AlphaMode = AlphaMode.Opaque,
        alphaCutoff: Float = 0f,
        metallic: Float = 0.2f,
        roughness: Float = 0.6f,
        emissive: Color = Color(0f, 0f, 0f, 0f),
        reflectance: Float = 0f,
    ): RenderDrawCommand = RenderDrawCommand(
        mesh = mesh,
        material = material,
        model = Mat4().translate(x, 0f, 0f),
        alphaMode = alphaMode,
        alphaCutoff = alphaCutoff,
        extraUniformFloats = skinnedMaterialFloats(
            palette = palette(poseOffset),
            baseColorFactor = Color.White,
            emissiveFactor = emissive,
            unlit = unlit,
            metallic = metallic,
            roughness = roughness,
            reflectance = reflectance,
        ),
    )

    private fun palette(yOffset: Float): FloatArray = Mat4().data + Mat4().translate(0f, yOffset, 0f).data

    private fun fakeMesh(format: VertexFormat) = object : Mesh {
        override val format = format
        override val sizeBytes = 0L
        override fun destroy() = Unit
    }

    private fun fakeMaterial(channelMask: Int = PbrChannelMask.ALL) = object : Material {
        override val pbrChannelMask: Int = channelMask
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }
}
