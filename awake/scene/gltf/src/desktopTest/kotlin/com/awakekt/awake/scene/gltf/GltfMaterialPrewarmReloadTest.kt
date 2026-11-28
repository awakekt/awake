/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.gltf

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.io.AssetSource
import com.awakekt.awake.engine.bootstrap.dsl.app
import com.awakekt.awake.engine.platform.dsl.requireService
import com.awakekt.awake.render.command.GpuDrawPreparationSource
import com.awakekt.awake.render.command.GpuDrawPreparer
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.scene.authoring.scene
import com.awakekt.awake.scene.rendering.mesh.PbrMaterial
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneAssetLibrary
import com.awakekt.awake.scene.runtime.SceneAssetReferences
import com.awakekt.awake.scene.runtime.SceneAssetResolver
import com.awakekt.awake.scene.runtime.SceneMeshLevels
import com.awakekt.awake.scene.runtime.SceneMeshLoad
import com.awakekt.awake.scene.runtime.SceneRenderableKey
import com.awakekt.awake.scene.runtime.prewarm
import com.awakekt.awake.scene.runtime.runPrewarms
import com.sun.management.ThreadMXBean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regression and zero-allocation tests for `gltf-material:` resolution during [prewarm] (#2001):
 * - A resolver swap (as in an in-place scene switch) while the GPU mesh remains in `retainedMeshes`
 * - `GltfSceneRetention` LRU eviction (`forget`) while the GPU mesh remains in `retainedMeshes`
 * - Nonexistent models and invalid material slots fail cleanly without looping
 * - Steady-state [runPrewarms] stepping and fast-path material checks allocate zero bytes per frame
 */
@OptIn(ExperimentalEncodingApi::class)
class GltfMaterialPrewarmReloadTest {

    @Test
    fun prewarmResolvesGltfMaterialAfterResolverSwapWhenMeshIsStillRetained() = runTest {
        val reads = mutableListOf<String>()
        val source = AssetSource { path ->
            reads += path.value
            if (path.value == EFFECT_PATH) Result.success(STATIC_TEXTURED_GLTF.encodeToByteArray()) else Result.failure(NoSuchElementException(path.value))
        }
        val firstResolver = GltfAssetResolver().apply { setAssetSource(source) }
        val secondResolver = GltfAssetResolver().apply { setAssetSource(source) }
        val swappable = SwappableResolver(firstResolver)
        val game = app {
            scene("effects") {
                retainedMeshBudgetBytes(RETAINED_BUDGET_BYTES)
                assets { resolver(swappable) }
            }
        }
        game.ready(TestRenderer())
        val runtime = game.requireService<SceneAppLifecycleRuntime>()
        val library = runtime.requireAssetLibrary()
        val effect = SceneAssetReferences(renderables = setOf(SceneRenderableKey(EFFECT_PATH, "gltf-material:$EFFECT_PATH")))

        try {
            val first = runtime.prewarm(effect)
            runPrewarmsUntil(library) { first.isReady }
            assertEquals(emptyMap(), first.failed)
            first.close()
            assertTrue(library.isMeshRetained(EFFECT_PATH), "the GPU mesh stays retained after closing the first prewarm")
            assertEquals(0, library.materialHolderCount("gltf-material:$EFFECT_PATH"))

            // Swap to a fresh resolver (as ProjectSceneRunner.switchTo does) that never preloaded EFFECT_PATH.
            swappable.target = secondResolver
            assertFalse(secondResolver.isPreloaded(EFFECT_PATH))

            val second = runtime.prewarm(effect)
            runPrewarmsUntil(library) { second.isReady }

            assertEquals(emptyMap(), second.failed, "prewarm reloads the GLB into the active resolver so gltf-material: resolves")
            assertTrue(secondResolver.isPreloaded(EFFECT_PATH))
            assertTrue(secondResolver.isMaterialLetGo("gltf-material:$EFFECT_PATH"), "CPU image bytes are released once uploaded/reused")
            assertEquals(1, library.meshHolderCount(EFFECT_PATH))
            assertEquals(1, library.materialHolderCount("gltf-material:$EFFECT_PATH"))
            second.close()
        } finally {
            game.dispose()
        }
    }

    @Test
    fun prewarmResolvesGltfMaterialAfterSceneRetentionEvictionWhileMeshIsRetained() = runTest {
        val skinnedBytes = skinnedTexturedTriangle().encodeToByteArray()
        val paths = listOf("assets/fx/a.gltf", "assets/fx/b.gltf", "assets/fx/c.gltf")
        val resolver = GltfAssetResolver().apply {
            maxRetainedScenes = 2
            setAssetSource(
                AssetSource { path ->
                    if (path.value in paths) Result.success(skinnedBytes) else Result.failure(NoSuchElementException(path.value))
                },
            )
        }
        val game = app {
            scene("swaps") {
                retainedMeshBudgetBytes(RETAINED_BUDGET_BYTES)
                assets { resolver(resolver) }
            }
        }
        game.ready(TestRenderer())
        val runtime = game.requireService<SceneAppLifecycleRuntime>()
        val library = runtime.requireAssetLibrary()

        fun refs(path: String) = SceneAssetReferences(
            renderables = setOf(SceneRenderableKey("gltf-primitive:$path#0", "gltf-material:$path#0")),
        )

        try {
            val prewarmA = runtime.prewarm(refs(paths[0]))
            runPrewarmsUntil(library) { prewarmA.isReady }
            assertEquals(emptyMap(), prewarmA.failed)
            prewarmA.close()
            assertTrue(library.isMeshRetained("gltf-primitive:${paths[0]}#0"))

            // Loading b and c exceeds maxRetainedScenes = 2, so GltfSceneRetention evicts a via forget(a).
            val prewarmB = runtime.prewarm(refs(paths[1]))
            runPrewarmsUntil(library) { prewarmB.isReady }
            val prewarmC = runtime.prewarm(refs(paths[2]))
            runPrewarmsUntil(library) { prewarmC.isReady }
            assertFalse(resolver.isPreloaded(paths[0]), "a was evicted by GltfSceneRetention")
            assertTrue(library.isMeshRetained("gltf-primitive:${paths[0]}#0"), "a's GPU mesh is still retained")

            // Re-prewarming a after eviction must reload it rather than failing with missing gltf-material:.
            val reloadA = runtime.prewarm(refs(paths[0]))
            runPrewarmsUntil(library) { reloadA.isReady }
            assertEquals(emptyMap(), reloadA.failed, "prewarm reloads evicted skinned model for its gltf-material:")
            assertEquals(1, library.materialHolderCount("gltf-material:${paths[0]}#0"))

            reloadA.close()
            prewarmB.close()
            prewarmC.close()
        } finally {
            game.dispose()
        }
    }

    @Test
    fun prewarmFailsCleanlyForMissingModelAndInvalidSlotWithoutLooping() = runTest {
        var validReads = 0
        var missingReads = 0
        val resolver = GltfAssetResolver().apply {
            setAssetSource(
                AssetSource { path ->
                    when (path.value) {
                        EFFECT_PATH -> {
                            validReads++
                            Result.success(STATIC_TEXTURED_GLTF.encodeToByteArray())
                        }
                        MISSING_PATH -> {
                            missingReads++
                            Result.failure(NoSuchElementException(path.value))
                        }
                        else -> Result.failure(NoSuchElementException(path.value))
                    }
                },
            )
        }
        val game = app {
            scene("errors") {
                assets {
                    mesh("unit-mesh") { TestMesh }
                    resolver(resolver)
                }
            }
        }
        game.ready(TestRenderer())
        val runtime = game.requireService<SceneAppLifecycleRuntime>()
        val library = runtime.requireAssetLibrary()

        try {
            val missing = runtime.prewarm(
                SceneAssetReferences(renderables = setOf(SceneRenderableKey("unit-mesh", "gltf-material:$MISSING_PATH"))),
            )
            runPrewarmsUntil(library) { missing.isReady }
            assertEquals(setOf("unit-mesh + gltf-material:$MISSING_PATH"), missing.failed.keys)
            assertEquals(1, missingReads, "missing model is attempted once without looping")
            missing.close()

            val badSlot = runtime.prewarm(
                SceneAssetReferences(renderables = setOf(SceneRenderableKey("unit-mesh", "gltf-material:$EFFECT_PATH#99"))),
            )
            runPrewarmsUntil(library) { badSlot.isReady }
            assertEquals(setOf("unit-mesh + gltf-material:$EFFECT_PATH#99"), badSlot.failed.keys)
            assertEquals(1, validReads, "valid model with unknown material slot is read once and fails without looping")
            badSlot.close()
        } finally {
            game.dispose()
        }
    }

    @Test
    fun prewarmQueueStepAndFastPathMaterialChecksAllocateZeroBytes() = runTest {
        val resolver = GltfAssetResolver().apply {
            preload(EFFECT_PATH, STATIC_TEXTURED_GLTF.encodeToByteArray())
        }
        val neverFinishes = PendingLoadResolver()
        val game = app {
            scene("zero-alloc") {
                assets {
                    resolver(resolver)
                    resolver(neverFinishes)
                }
            }
        }
        game.ready(TestRenderer())
        val runtime = game.requireService<SceneAppLifecycleRuntime>()
        val library = runtime.requireAssetLibrary()
        val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val effect = SceneAssetReferences(renderables = setOf(SceneRenderableKey(EFFECT_PATH, "gltf-material:$EFFECT_PATH")))

        try {
            // 1. Many open, ready prewarm holds: stepping each frame must allocate 0 bytes.
            val holds = List(HELD_PREWARMS) { runtime.prewarm(effect) }
            library.runPrewarms()
            assertTrue(holds.all { it.isReady && it.failed.isEmpty() })

            assertZeroAlloc("ready held prewarms") { library.runPrewarms() }

            // 2. Active pending prewarm polling an in-flight model load: stepping each frame must allocate 0 bytes.
            val pending = runtime.prewarm(
                SceneAssetReferences(renderables = setOf(SceneRenderableKey(PENDING_MESH, "skinned-material"))),
            )
            library.runPrewarms()
            assertFalse(pending.isReady)

            assertZeroAlloc("polling pending prewarm load") { library.runPrewarms() }

            // 3. Fast-path loadMesh & non-gltf loadMaterial checks on GltfAssetResolver: 0 bytes.
            assertZeroAlloc("preloaded loadMesh") { resolver.loadMesh(EFFECT_PATH, background) }
            assertZeroAlloc("non-gltf loadMaterial") { resolver.loadMaterial("skinned-material", background) }

            pending.close()
            holds.forEach { it.close() }
        } finally {
            background.cancel()
            game.dispose()
        }
    }

    private fun assertZeroAlloc(label: String, action: () -> Unit) {
        repeat(WARMUP) { action() }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        val windows = LongArray(WINDOWS)
        repeat(WINDOWS) { window ->
            val before = bean.currentThreadAllocatedBytes
            repeat(FRAMES) { action() }
            windows[window] = bean.currentThreadAllocatedBytes - before
        }
        assertEquals(0L, windows.min(), "$label allocated in every window: ${windows.toList()}")
    }

    private suspend fun runPrewarmsUntil(library: SceneAssetLibrary, done: () -> Boolean) {
        repeat(ATTEMPTS) {
            library.runPrewarms()
            if (done()) return
            withContext(Dispatchers.Default) { delay(WAIT_MILLIS) }
        }
        fail("The prewarm did not finish")
    }

    private class SwappableResolver(var target: GltfAssetResolver) : SceneAssetResolver {
        override fun canResolveMesh(name: String): Boolean = target.canResolveMesh(name)
        override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh? = target.createMesh(runtime, name)
        override fun canResolveMaterial(name: String): Boolean = target.canResolveMaterial(name)
        override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material? = target.createMaterial(runtime, name)
        override fun sharedMaterialKey(name: String): String? = target.sharedMaterialKey(name)
        override fun onMaterialReused(name: String) = target.onMaterialReused(name)
        override fun materialDefaults(name: String): PbrMaterial? = target.materialDefaults(name)
        override fun materialDefaults(mesh: String, material: String): PbrMaterial? = target.materialDefaults(mesh, material)
        override fun defaultCullMode(mesh: String, material: String): CullMode? = target.defaultCullMode(mesh, material)
        override fun meshLevels(name: String): SceneMeshLevels? = target.meshLevels(name)
        override fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? = target.loadMesh(name, scope)
        override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? = target.loadMaterial(name, scope)
    }

    private class PendingLoadResolver : SceneAssetResolver {
        private val pendingLoad = object : SceneMeshLoad {
            override val failure: Throwable? = null
            override fun poll(): Boolean = false
            override fun close() = Unit
        }

        override fun canResolveMesh(name: String): Boolean = name == PENDING_MESH
        override fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? = if (name == PENDING_MESH) pendingLoad else null
    }

    private object TestMesh : Mesh {
        override val format = VertexFormat.PositionNormalColor
        override val sizeBytes = 64L
        override fun destroy() = Unit
    }

    private class TestRenderer :
        NoopRenderer(),
        GpuDrawPreparationSource {
        override val gpuDrawPreparer = GpuDrawPreparer { _, _, _ -> null }
    }

    private fun skinnedTexturedTriangle(): String {
        fun floats(vararg values: Float): ByteArray = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            .apply { values.forEach(::putFloat) }.array()
        val positions = floats(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
        val indices = byteArrayOf(0, 0, 1, 0, 2, 0, 0, 0)
        val joints = ByteArray(12)
        val weights = floats(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
        val uvs = floats(0f, 0f, 1f, 0f, 0f, 1f)
        val inverseBind = floats(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        val buffer = positions + indices + joints + weights + uvs + inverseBind
        var offset = 0
        val views = listOf(positions, indices, joints, weights, uvs, inverseBind).joinToString(",") { part ->
            """{"buffer":0,"byteOffset":$offset,"byteLength":${if (part === indices) 6 else part.size}}""".also { offset += part.size }
        }
        return """
            {
              "buffers": [{"uri":"data:application/octet-stream;base64,${Base64.encode(buffer)}","byteLength":${buffer.size}}],
              "bufferViews": [$views],
              "accessors": [
                {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"},
                {"bufferView":2,"componentType":5121,"count":3,"type":"VEC4"},
                {"bufferView":3,"componentType":5126,"count":3,"type":"VEC4"},
                {"bufferView":4,"componentType":5126,"count":3,"type":"VEC2"},
                {"bufferView":5,"componentType":5126,"count":1,"type":"MAT4"}
              ],
              "materials": [{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],
              "textures": [{"source":0}],
              "images": [{"uri":"data:image/png;base64,$PIXEL_PNG"}],
              "meshes": [{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":2,"WEIGHTS_0":3,"TEXCOORD_0":4},"indices":1,"material":0}]}],
              "nodes": [{"name":"Root"}, {"mesh":0,"skin":0}],
              "skins": [{"inverseBindMatrices":5,"joints":[0]}],
              "scenes": [{"nodes":[0,1]}],
              "scene": 0
            }
        """.trimIndent()
    }

    private companion object {
        const val EFFECT_PATH = "assets/fx/spark.gltf"
        const val MISSING_PATH = "assets/fx/missing.glb"
        const val PENDING_MESH = "assets/fx/pending.model"
        const val RETAINED_BUDGET_BYTES = 1024L * 1024L
        const val HELD_PREWARMS = 64
        const val WARMUP = 20_000
        const val WINDOWS = 5
        const val FRAMES = 1_000
        const val ATTEMPTS = 400
        const val WAIT_MILLIS = 5L
        const val PIXEL_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        const val BUFFER = "AAAAAAAAAAAAAAAAAACAPwAAAAAAAAAAAAAAAAAAgD8AAAAAAAABAAIA"
        val STATIC_TEXTURED_GLTF = """
            {
              "buffers": [{"uri":"data:application/octet-stream;base64,$BUFFER","byteLength":42}],
              "bufferViews": [{"buffer":0,"byteOffset":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":6}],
              "accessors": [
                {"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                {"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}
              ],
              "materials": [{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],
              "textures": [{"source":0}],
              "images": [{"uri":"data:image/png;base64,$PIXEL_PNG"}],
              "meshes": [{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],
              "nodes": [{"mesh":0}], "scenes": [{"nodes":[0]}], "scene": 0
            }
        """.trimIndent()
    }
}
