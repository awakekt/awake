/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.io.AssetSource
import com.awakekt.awake.engine.bootstrap.dsl.app
import com.awakekt.awake.engine.platform.dsl.requireService
import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.render.texture.PbrTextureSet
import com.awakekt.awake.render.texture.RenderTarget
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.scene.authoring.scene
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.document.SceneLoader
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.rendering.mesh.DetailPin
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.prewarm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Verifies that concurrent uploads of the same releasable glTF model at different `textureMipSkip`
 * values ([DetailPin] = 0 vs unpinned/prewarm = `renderer.textureMipSkip`) never fall back to a
 * plain white `1x1` texture after the first upload drops CPU image copies.
 */
class ProjectSpawnDetailPinReleaseTest {
    @Test
    fun prewarmAndDetailPinnedSpawnBothUploadRealTextureAtOwnMipSkip() = runTest {
        val env = play(initialMipSkip = 2)
        val project = env.project
        val game = env.game
        val runtime = env.runtime
        val renderer = env.renderer
        try {
            val owner = runtime.world.create().also {
                runtime.world.add(it, Transform())
                runtime.world.add(it, DetailPin)
            }
            val prewarm = runtime.prewarm(modelNode("PrewarmGlow"))
            val pinned = runtime.spawn(project, modelNode("PinnedGlow"))
            runtime.world.add(pinned.root, Transform(parent = owner))

            game.updateUntil { prewarm.isReady && runtime.world.get<MeshRenderer>(pinned.root) != null }

            val pinnedMat = runtime.world.get<MeshRenderer>(pinned.root)!!.material as TrackedMaterial
            assertEquals(0, pinnedMat.mipSkip, "DetailPin child must upload at mipSkip=0")
            assertFalse(pinnedMat.isPlainWhiteFallback, "DetailPin glow must not fall back to 1x1 white PLAIN_TEXTURE")
            assertEquals(TEX_SIZE, pinnedMat.textureWidth)
            assertEquals(TEX_SIZE, pinnedMat.textureHeight)
            assertTrue(
                renderer.createdMaterials.none { it.isPlainWhiteFallback },
                "no upload may silently fall back to 1x1 white PLAIN_TEXTURE",
            )
            assertTrue(
                renderer.createdMaterials.any { it.mipSkip == 2 && !it.isPlainWhiteFallback },
                "prewarm uploaded real texture at global mipSkip=2",
            )
            assertTrue(project.models.isMaterialLetGo(MATERIAL), "CPU image bytes still drop after reload and upload")

            pinned.despawn()
            prewarm.close()
            assertEquals(0, renderer.liveMaterials, "all GPU materials freed after despawn and prewarm close")
        } finally {
            game.dispose()
        }
    }

    @Test
    fun concurrentPinnedAndUnpinnedWaitersBothUploadRealTexture() = runTest {
        val env = play(initialMipSkip = 2)
        val project = env.project
        val game = env.game
        val runtime = env.runtime
        val renderer = env.renderer
        try {
            val player = runtime.world.create().also {
                runtime.world.add(it, Transform())
                runtime.world.add(it, DetailPin)
            }
            val worldMask = runtime.spawn(project, modelNode("WorldMask"))
            runtime.world.add(worldMask.root, Transform(parent = player))
            val portraitMask = runtime.spawn(project, modelNode("PortraitMask"))

            game.updateUntil {
                runtime.world.get<MeshRenderer>(worldMask.root) != null &&
                    runtime.world.get<MeshRenderer>(portraitMask.root) != null
            }

            val worldMat = runtime.world.get<MeshRenderer>(worldMask.root)!!.material as TrackedMaterial
            val portraitMat = runtime.world.get<MeshRenderer>(portraitMask.root)!!.material as TrackedMaterial
            assertEquals(0, worldMat.mipSkip, "pinned world mask uploads at mipSkip=0")
            assertEquals(2, portraitMat.mipSkip, "unpinned portrait mask uploads at mipSkip=2")
            assertNotSame(worldMat, portraitMat)
            assertFalse(worldMat.isPlainWhiteFallback, "world mask must keep real texture")
            assertFalse(portraitMat.isPlainWhiteFallback, "portrait mask must not fall back to 1x1 white PLAIN_TEXTURE")
            assertEquals(TEX_SIZE, portraitMat.textureWidth)
            assertEquals(TEX_SIZE, portraitMat.textureHeight)
            assertTrue(project.models.isMaterialLetGo(MATERIAL), "CPU image bytes still drop after both uploads")

            worldMask.despawn()
            portraitMask.despawn()
            assertEquals(0, renderer.liveMaterials, "all GPU materials freed on despawn")
        } finally {
            game.dispose()
        }
    }

    private suspend fun play(initialMipSkip: Int): Quad {
        val files = mapOf(
            "awake.project.json" to MANIFEST,
            "scenes/main.scene.json" to SCENE,
            MODEL to texturedGltf(coloredPng()),
        )
        val project = loadProject(AssetSource { path -> runCatching { files.getValue(path.value).encodeToByteArray() } })
        val renderer = TextureTrackingRenderer(initialMipSkip)
        val game = app { scene("play") { runProject(project) } }
        game.ready(renderer)
        game.update(DELTA, WIDTH, HEIGHT)
        return Quad(project, game, game.requireService<SceneAppLifecycleRuntime>(), renderer)
    }

    private suspend fun AwakeAppLifecycle.updateUntil(done: () -> Boolean) {
        repeat(ATTEMPTS) {
            update(DELTA, WIDTH, HEIGHT)
            if (done()) return
            withContext(Dispatchers.Default) { delay(WAIT_MILLIS) }
        }
        fail("Timed out waiting for spawned textured models to attach")
    }

    private fun modelNode(name: String): SceneNode = SceneLoader.decode(
        """
        { "version": 1, "nodes": [
          { "name": "$name", "components": [ { "component": "meshRenderer", "mesh": "$MODEL", "material": "$MATERIAL" } ] }
        ] }
        """.trimIndent(),
    ).nodes.single()

    private data class Quad(
        val project: LoadedProject,
        val game: AwakeAppLifecycle,
        val runtime: SceneAppLifecycleRuntime,
        val renderer: TextureTrackingRenderer,
    )

    private class TrackedMaterial(
        val mipSkip: Int,
        val textureWidth: Int,
        val textureHeight: Int,
        val isPlainWhiteFallback: Boolean,
        private val onDestroy: () -> Unit,
    ) : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = onDestroy()
    }

    private class TextureTrackingRenderer(initialMipSkip: Int) :
        NoopRenderer(),
        GpuDrawPreparationSource {
        override var textureMipSkip: Int = initialMipSkip
        override val gpuDrawPreparer = GpuDrawPreparer { _, _, _ -> null }
        val createdMaterials = mutableListOf<TrackedMaterial>()
        var liveMaterials = 0
            private set

        override fun createMaterial(
            texture: TextureAsset?,
            renderTarget: RenderTarget?,
            uniformFloatCount: Int,
            pbrTextures: PbrTextureSet?,
        ): Material {
            liveMaterials++
            val plainWhite = texture != null &&
                texture.width == 1 &&
                texture.height == 1 &&
                texture.data.contentEquals(byteArrayOf(-1, -1, -1, -1))
            return TrackedMaterial(
                mipSkip = textureMipSkip,
                textureWidth = texture?.width ?: 0,
                textureHeight = texture?.height ?: 0,
                isPlainWhiteFallback = plainWhite,
            ) { liveMaterials-- }.also { createdMaterials += it }
        }
    }

    private fun coloredPng(): ByteArray = ByteArrayOutputStream().also { out ->
        val img = BufferedImage(TEX_SIZE, TEX_SIZE, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until TEX_SIZE) {
            for (x in 0 until TEX_SIZE) img.setRGB(x, y, 0x80CC2244.toInt())
        }
        ImageIO.write(img, "png", out)
    }.toByteArray()

    private fun texturedGltf(pngBytes: ByteArray): String {
        val positions = floatBytes(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val uvs = floatBytes(0f, 0f, 1f, 0f, 0f, 1f)
        val indices = byteArrayOf(0, 0, 1, 0, 2, 0)
        val buffer = positions + uvs + indices
        return """
        {
          "asset": {"version": "2.0"},
          "buffers": [{"uri": "data:application/octet-stream;base64,${Base64.encode(buffer)}", "byteLength": ${buffer.size}}],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": ${positions.size}},
            {"buffer": 0, "byteOffset": ${positions.size}, "byteLength": ${uvs.size}},
            {"buffer": 0, "byteOffset": ${positions.size + uvs.size}, "byteLength": 6}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3", "min": [0,0,0], "max": [1,1,0]},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC2"},
            {"bufferView": 2, "componentType": 5123, "count": 3, "type": "SCALAR"}
          ],
          "images": [{"uri": "data:image/png;base64,${Base64.encode(pngBytes)}"}],
          "textures": [{"source": 0}],
          "materials": [{"pbrMetallicRoughness": {"baseColorTexture": {"index": 0}}, "alphaMode": "MASK", "alphaCutoff": 0.5}],
          "meshes": [{"primitives": [{"attributes": {"POSITION": 0, "TEXCOORD_0": 1}, "indices": 2, "material": 0}]}],
          "nodes": [{"name": "Mask", "mesh": 0}],
          "scenes": [{"nodes": [0]}],
          "scene": 0
        }
        """.trimIndent()
    }

    private fun floatBytes(vararg values: Float): ByteArray = ByteArray(values.size * 4).also { out ->
        values.forEachIndexed { index, value ->
            val bits = value.toRawBits()
            for (byte in 0 until 4) out[index * 4 + byte] = (bits ushr (byte * 8)).toByte()
        }
    }

    private companion object {
        const val DELTA = 1f / 60f
        const val WIDTH = 800f
        const val HEIGHT = 600f
        const val ATTEMPTS = 400
        const val WAIT_MILLIS = 5L
        const val TEX_SIZE = 4
        const val MODEL = "models/mask.gltf"
        const val MATERIAL = "gltf-material:$MODEL"
        const val MANIFEST =
            """{"formatVersion":1,"id":"com.example.detailpin","name":"DetailPin","version":"1.0.0","entryScene":"scenes/main.scene.json"}"""
        const val SCENE = """{ "version": 1, "name": "main", "nodes": [ { "name": "Root" } ] }"""
    }
}
