/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.gltf

import com.awakekt.awake.core.animation.AnimationChannel
import com.awakekt.awake.core.animation.AnimationClip
import com.awakekt.awake.core.animation.AnimationProperty
import com.awakekt.awake.core.animation.AnimationSampler
import com.awakekt.awake.core.animation.Bone
import com.awakekt.awake.core.animation.Skeleton
import com.awakekt.awake.core.animation.Skin
import com.awakekt.awake.core.geometry.MorphTarget
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GltfMorphTargetAndWriterTest {
    @Test
    fun glbWriterRoundTripsSkinnedTexturedAnimatedAndMorphTargetedMesh() {
        val (skeleton, skin, clip) = buildSampleRig()
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val fakeJpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 5, 6, 7, 8)
        val mesh = buildSampleMesh(fakePng, fakeJpg)

        val glbBytes = GlbWriter.write(listOf(mesh), skeleton, skin, mapOf("idle" to clip))
        val parsed = GltfParser.parseSkinned(glbBytes)
        assertTrue(parsed.skeleton.bones.size >= 2)
        assertEquals("Root", parsed.skeleton.bones[0].name)
        assertEquals("Head", parsed.skeleton.bones[1].name)
        assertEquals(1, parsed.skins.size)
        assertEquals(2, parsed.skins[0].joints.size)
        assertEquals(1, parsed.clips.size)
        assertEquals("idle", parsed.clips[0].name)

        val parsedMesh = parsed.primitives[0][0]
        assertEquals(3, parsedMesh.vertexCount)
        assertEquals(GltfAlphaMode.MASK, parsedMesh.alphaMode)
        assertTrue(parsedMesh.doubleSided)
        assertContentEquals(fakePng, assertNotNull(parsedMesh.baseColorImageBytes))
        assertContentEquals(fakeJpg, assertNotNull(parsedMesh.normalImageBytes))

        val target = GltfMorphTargetReader.readMorphTargets(glbBytes).getValue(0)[0][0]
        assertEquals("smile", target.id)
        assertEquals(0.05f, target.positionDeltas[0], 1e-5f)
        assertEquals(0.03f, target.positionDeltas[4], 1e-5f)
        assertEquals(0.1f, assertNotNull(target.normalDeltas)[1], 1e-5f)
    }

    private fun buildSampleRig(): Triple<Skeleton, Skin, AnimationClip> {
        val skeleton = Skeleton(
            bones = listOf(
                Bone(Vec3f(0f, 0f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, listOf(1), "Root"),
                Bone(Vec3f(0f, 1f, 0f), Quat.IDENTITY, Vec3f(1f, 1f, 1f), null, emptyList(), "Head"),
            ),
            roots = listOf(0),
        )
        val skin = Skin(listOf(0, 1), listOf(Mat4(), Mat4()))
        val clip = AnimationClip(
            name = "idle",
            channels = listOf(
                AnimationChannel(
                    targetBone = 1,
                    property = AnimationProperty.Rotation,
                    sampler = AnimationSampler(floatArrayOf(0f, 1f), floatArrayOf(0f, 0f, 0f, 1f, 0f, 0.1f, 0f, 0.995f), 4),
                ),
            ),
        )
        return Triple(skeleton, skin, clip)
    }

    private fun buildSampleMesh(baseColorPng: ByteArray, normalJpg: ByteArray): GlbExportMesh = GlbExportMesh(
        name = "head_mesh",
        positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
        material = GlbExportMaterial(
            name = "skin_mat",
            baseColorFactor = floatArrayOf(0.9f, 0.8f, 0.7f, 1f),
            metallicFactor = 0.1f,
            roughnessFactor = 0.55f,
            surface = GlbExportSurface(alphaMode = GltfAlphaMode.MASK, doubleSided = true),
            textures = GlbExportTextureSet(baseColor = baseColorPng, normal = normalJpg),
        ),
        deformation = GlbExportDeformation(
            jointIndices = intArrayOf(0, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0),
            jointWeights = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f),
            morphTargets = listOf(
                MorphTarget(
                    id = "smile",
                    positionDeltas = floatArrayOf(0.05f, 0.02f, 0f, 0f, 0.03f, 0f, -0.05f, 0.02f, 0f),
                    normalDeltas = floatArrayOf(0f, 0.1f, 0f, 0f, 0.1f, 0f, 0f, 0.1f, 0f),
                ),
            ),
        ),
    )

    @Test
    fun gltfMorphTargetReaderDecodesSparseTargetAccessors() {
        // Sparse accessor with 3 vertices where only vertex 2 has a non-zero delta (0.25, -0.5, 0.75).
        val bin = GlbBinaryBuffer(64)
        bin.writeU16Le(2)
        bin.align4()
        val valOffset = bin.size
        bin.writeFloatLe(0.25f)
        bin.writeFloatLe(-0.5f)
        bin.writeFloatLe(0.75f)
        val binBytes = bin.toByteArray()

        val gltfJson = """
            {
              "asset": {"version": "2.0"},
              "buffers": [{"uri": "sparse.bin", "byteLength": ${binBytes.size}}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": 2},
                {"buffer": 0, "byteOffset": $valOffset, "byteLength": 12}
              ],
              "accessors": [
                {
                  "componentType": 5126,
                  "count": 3,
                  "type": "VEC3",
                  "sparse": {
                    "count": 1,
                    "indices": {"bufferView": 0, "componentType": 5123},
                    "values": {"bufferView": 1}
                  }
                }
              ],
              "meshes": [
                {
                  "name": "sparse_mesh",
                  "extras": {"targetNames": ["brow_raise"]},
                  "primitives": [{"targets": [{"POSITION": 0}]}]
                }
              ]
            }
        """.trimIndent().encodeToByteArray()

        val morphs = GltfMorphTargetReader.readMorphTargets(gltfJson, mapOf("sparse.bin" to binBytes))
        val target = morphs.getValue(0)[0][0]
        assertEquals("brow_raise", target.id)
        assertEquals(0f, target.positionDeltas[0], 1e-6f)
        assertEquals(0.25f, target.positionDeltas[6], 1e-6f)
        assertEquals(-0.5f, target.positionDeltas[7], 1e-6f)
        assertEquals(0.75f, target.positionDeltas[8], 1e-6f)
    }
}
