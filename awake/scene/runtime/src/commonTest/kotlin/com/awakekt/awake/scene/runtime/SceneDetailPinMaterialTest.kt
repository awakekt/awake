/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.animation.SocketAttachmentComponent
import com.awakekt.awake.scene.rendering.mesh.DetailPin
import com.awakekt.awake.scene.rendering.mesh.LodGroup
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneMeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies [DetailPin] full-resolution (`mipSkip = 0`) texture protection in [SceneAssetLibrary]:
 * initial resolve exemption, coexistence with crowd `mipSkip > 0` variants of the same material,
 * live asynchronous upgrade/downgrade on pin changes, exception-safe `textureMipSkip` restoration,
 * and leak-free release/dispose lifecycle.
 */
class SceneDetailPinMaterialTest {
    @Test
    fun pinnedEntityAndDescendantsResolveAtMipSkipZeroWhileCrowdKeepsGlobalMipSkip() = runTest {
        val uploads = mutableListOf<Pair<String, Int>>()
        val built = mutableListOf<TrackedMaterial>()
        val resolver = object : SceneAssetResolver {
            override fun canResolveMesh(name: String): Boolean = true
            override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh = TrackedMesh()
            override fun canResolveMaterial(name: String): Boolean = true
            override fun sharedMaterialKey(name: String): String = "digest:$name"
            override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
                uploads += name to runtime.renderer.textureMipSkip
                return TrackedMaterial(runtime.renderer.textureMipSkip).also { built += it }
            }
        }
        val renderer = MipTrackingRenderer(initialMipSkip = 2)
        val library = SceneAssetLibrary(emptyMap(), emptyMap(), emptyMap(), dynamicResolvers = listOf(resolver))
        val runtime = readyRuntime(renderer, library)
        try {
            val crowd = runtime.world.create().also { runtime.world.add(it, Transform()) }
            val player = runtime.world.create().also {
                runtime.world.add(it, Transform())
                runtime.world.add(it, DetailPin)
            }
            val hatChild = runtime.world.create().also { runtime.world.add(it, Transform(parent = player)) }
            val weaponSocket = runtime.world.create().also {
                runtime.world.add(it, Transform())
                runtime.world.add(it, SocketAttachmentComponent(targetEntity = player))
            }

            val crowdReq = SceneRenderableRequest(crowd, SceneMeshRenderer("hat.glb", "gltf-material:hat"))
            val hatReq = SceneRenderableRequest(hatChild, SceneMeshRenderer("hat.glb", "gltf-material:hat"))
            val weaponReq = SceneRenderableRequest(weaponSocket, SceneMeshRenderer("hat.glb", "gltf-material:hat"))

            val crowdRenderer = library.resolve(runtime, crowdReq)
            assertEquals(2, renderer.textureMipSkip, "global textureMipSkip stays 2")
            assertEquals(2, (crowdRenderer.material as TrackedMaterial).uploadedMipSkip)
            assertTrue(library.isMaterialBuiltFor(runtime, crowdReq))
            assertFalse(library.isMaterialBuiltFor(runtime, hatReq), "pinned child needs mipSkip=0 variant, not crowd mipSkip=2")

            val hatRenderer = library.resolve(runtime, hatReq)
            assertEquals(2, renderer.textureMipSkip, "renderer textureMipSkip is restored after pinned upload")
            assertEquals(0, (hatRenderer.material as TrackedMaterial).uploadedMipSkip)
            assertNotSame(crowdRenderer.material, hatRenderer.material, "pinned and unpinned variants are distinct")
            assertTrue(library.isMaterialBuiltFor(runtime, weaponReq), "second pinned entity reuses live mipSkip=0 material")

            val weaponRenderer = library.resolve(runtime, weaponReq)
            assertSame(hatRenderer.material, weaponRenderer.material, "pinned socket attachment shares mipSkip=0 GPU material")
            assertEquals(listOf("gltf-material:hat" to 2, "gltf-material:hat" to 0), uploads)

            library.releaseRenderable(crowdReq)
            assertEquals(1, built[0].destroyCount, "crowd mipSkip=2 material freed once unpinned holder releases")
            assertEquals(0, built[1].destroyCount, "pinned mipSkip=0 material stays alive")

            library.releaseRenderable(hatReq)
            assertEquals(0, built[1].destroyCount, "shared mipSkip=0 material stays alive while weapon holds it")
            library.releaseRenderable(weaponReq)
            assertEquals(1, built[1].destroyCount, "pinned mipSkip=0 material destroyed on last release")
            assertEquals(0, library.materialHolderCount("gltf-material:hat"))
        } finally {
            runtime.dispose()
        }
    }

    @Test
    fun addingAndRemovingDetailPinUpgradesAndDowngradesAsynchronouslyAndUpdatesLod() = runTest {
        val pendingLoads = mutableListOf<ManualLoad>()
        val built = mutableListOf<TrackedMaterial>()
        val releasedCpuCopies = mutableSetOf<String>()
        val resolver = object : SceneAssetResolver {
            override fun canResolveMesh(name: String): Boolean = true
            override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh = TrackedMesh()
            override fun meshLevels(name: String): SceneMeshLevels? =
                if (name == "body.glb") SceneMeshLevels(listOf("lod1:body.glb"), floatArrayOf(0.2f, 0f)) else null

            override fun canResolveMaterial(name: String): Boolean = true
            override fun sharedMaterialKey(name: String): String = "digest:$name"
            override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? {
                if (name !in releasedCpuCopies) return null
                return ManualLoad { releasedCpuCopies -= name }.also { pendingLoads += it }
            }

            override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
                releasedCpuCopies += name
                return TrackedMaterial(runtime.renderer.textureMipSkip).also { built += it }
            }
        }
        val renderer = MipTrackingRenderer(initialMipSkip = 2)
        val library = SceneAssetLibrary(emptyMap(), emptyMap(), emptyMap(), dynamicResolvers = listOf(resolver))
        val runtime = readyRuntime(renderer, library)
        try {
            val player = runtime.world.create().also { runtime.world.add(it, Transform()) }
            val bodyPart = runtime.world.create().also { runtime.world.add(it, Transform(parent = player)) }
            val staticProp = runtime.world.create().also { runtime.world.add(it, Transform()) }

            val bodyReq = SceneRenderableRequest(bodyPart, SceneMeshRenderer("body.glb", "gltf-material:body"))
            val propReq = SceneRenderableRequest(staticProp, SceneMeshRenderer("prop.glb", "gltf-material:prop"))
            runtime.world.attachRenderable(bodyReq, library.resolve(runtime, bodyReq))
            runtime.world.attachRenderable(propReq, library.resolve(runtime, propReq))

            val initialBodyMat = runtime.world.get<MeshRenderer>(bodyPart)!!.material as TrackedMaterial
            assertEquals(2, initialBodyMat.uploadedMipSkip)
            assertEquals(2, (runtime.world.get<MeshRenderer>(staticProp)!!.material as TrackedMaterial).uploadedMipSkip)

            // Adding DetailPin on the player root schedules an async reload for released CPU material bytes.
            runtime.world.add(player, DetailPin)
            library.syncDetailPinMaterials(runtime)
            assertEquals(1, pendingLoads.size, "async reload started for pinned child whose CPU bytes were released")
            assertSame(initialBodyMat, runtime.world.get<MeshRenderer>(bodyPart)!!.material, "old material stays active while loading")

            // Complete async reload -> next sync swaps MeshRenderer + LodGroup to mipSkip=0 and releases old mipSkip=2 hold.
            pendingLoads.single().complete()
            library.syncDetailPinMaterials(runtime)
            assertTrue(pendingLoads.single().closed, "completed load is closed")
            val upgradedBodyMat = runtime.world.get<MeshRenderer>(bodyPart)!!.material as TrackedMaterial
            assertEquals(0, upgradedBodyMat.uploadedMipSkip, "pinned child upgraded to mipSkip=0")
            assertEquals(1, initialBodyMat.destroyCount, "old mipSkip=2 material destroyed after swap")
            val lodGroup = runtime.world.get<LodGroup>(bodyPart)!!
            assertTrue(lodGroup.levels.all { it.material === upgradedBodyMat }, "LodGroup levels updated to full-res material")
            assertEquals(2, (runtime.world.get<MeshRenderer>(staticProp)!!.material as TrackedMaterial).uploadedMipSkip)

            // Removing DetailPin downgrades the previously upgraded child back to global mipSkip=2 and frees mipSkip=0 VRAM.
            runtime.world.remove(player, DetailPin::class)
            library.syncDetailPinMaterials(runtime)
            assertEquals(2, pendingLoads.size, "async reload started to restore mipSkip=2 variant")
            pendingLoads.last().complete()
            library.syncDetailPinMaterials(runtime)
            val downgradedBodyMat = runtime.world.get<MeshRenderer>(bodyPart)!!.material as TrackedMaterial
            assertEquals(2, downgradedBodyMat.uploadedMipSkip)
            assertEquals(1, upgradedBodyMat.destroyCount, "mipSkip=0 material destroyed once pin is removed")

            library.releaseRenderable(bodyReq)
            library.releaseRenderable(propReq)
            assertTrue(built.all { it.destroyCount == 1 }, "every created GPU material destroyed exactly once")
            assertEquals(0, library.materialHolderCount("gltf-material:body"))
        } finally {
            runtime.dispose()
        }
    }

    @Test
    fun releasingEntityMidAsyncUpgradeCancelsLoadAndRestoresMipSkipOnCreateError() = runTest {
        val load = ManualLoad {}
        var failCreate = false
        val resolver = object : SceneAssetResolver {
            override fun canResolveMesh(name: String): Boolean = true
            override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh = TrackedMesh()
            override fun canResolveMaterial(name: String): Boolean = true
            override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? =
                if (name == "gltf-material:async") load else null

            override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
                if (failCreate) error("boom")
                return TrackedMaterial(runtime.renderer.textureMipSkip)
            }
        }
        val renderer = MipTrackingRenderer(initialMipSkip = 2)
        val library = SceneAssetLibrary(emptyMap(), emptyMap(), emptyMap(), dynamicResolvers = listOf(resolver))
        val runtime = readyRuntime(renderer, library)
        try {
            val entity = runtime.world.create().also { runtime.world.add(it, Transform()) }
            val req = SceneRenderableRequest(entity, SceneMeshRenderer("m.glb", "gltf-material:async"))
            val initial = library.resolve(runtime, req).material as TrackedMaterial
            runtime.world.add(entity, DetailPin)
            library.syncDetailPinMaterials(runtime)
            assertFalse(load.closed)

            // Releasing the renderable while its pin upgrade is in flight must close the load and release the initial hold.
            library.releaseRenderable(req)
            assertTrue(load.closed, "in-flight refresh load closed on releaseRenderable")
            assertEquals(1, initial.destroyCount)

            // Exception during pinned material creation must still restore renderer.textureMipSkip.
            val pinned = runtime.world.create().also {
                runtime.world.add(it, Transform())
                runtime.world.add(it, DetailPin)
            }
            failCreate = true
            assertFailsWith<IllegalStateException> {
                library.resolve(runtime, SceneRenderableRequest(pinned, SceneMeshRenderer("m.glb", "gltf-material:fail")))
            }
            assertEquals(2, renderer.textureMipSkip, "renderer.textureMipSkip restored after exception")
        } finally {
            runtime.dispose()
        }
    }

    @Test
    fun pollEntryReloadsInsteadOfUsingReleasedCpuBytesWhenAnotherConsumerConsumedTheLoad() = runTest {
        val pendingLoads = mutableListOf<ManualLoad>()
        val releasedCpuCopies = mutableSetOf<String>()
        var createdWhileReleased = 0
        val resolver = object : SceneAssetResolver {
            override fun canResolveMesh(name: String): Boolean = true
            override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh = TrackedMesh()
            override fun canResolveMaterial(name: String): Boolean = true
            override fun sharedMaterialKey(name: String): String = "digest:$name"
            override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? {
                if (name !in releasedCpuCopies) return null
                return ManualLoad { releasedCpuCopies -= name }.also { pendingLoads += it }
            }

            override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
                if (name in releasedCpuCopies) createdWhileReleased++
                releasedCpuCopies += name
                return TrackedMaterial(runtime.renderer.textureMipSkip)
            }
        }
        val renderer = MipTrackingRenderer(initialMipSkip = 2)
        val library = SceneAssetLibrary(emptyMap(), emptyMap(), emptyMap(), dynamicResolvers = listOf(resolver))
        val runtime = readyRuntime(renderer, library)
        try {
            val matName = "gltf-material:race"
            val entity = runtime.world.create().also { runtime.world.add(it, Transform()) }
            val req = SceneRenderableRequest(entity, SceneMeshRenderer("m.glb", matName))
            runtime.world.attachRenderable(req, library.resolve(runtime, req))

            runtime.world.add(entity, DetailPin)
            library.syncDetailPinMaterials(runtime)
            assertEquals(1, pendingLoads.size)

            // Complete the reload, then simulate a prewarm or sibling upload re-releasing CPU bytes before poll runs.
            pendingLoads.single().complete()
            releasedCpuCopies += matName

            library.syncDetailPinMaterials(runtime)
            assertEquals(0, createdWhileReleased, "pollEntry must re-queue reload instead of creating from released bytes")
            assertEquals(2, pendingLoads.size, "a fresh reload was queued when CPU bytes were already released")

            pendingLoads.last().complete()
            library.syncDetailPinMaterials(runtime)
            assertEquals(0, createdWhileReleased)
            assertEquals(0, (runtime.world.get<MeshRenderer>(entity)!!.material as TrackedMaterial).uploadedMipSkip)

            library.releaseRenderable(req)
        } finally {
            runtime.dispose()
        }
    }

    private class ManualLoad(private val onComplete: () -> Unit) : SceneMeshLoad {
        private var ready = false
        var closed = false
        override val failure: Throwable? = null
        fun complete() {
            ready = true
            onComplete()
        }

        override fun poll(): Boolean = ready
        override fun close() {
            closed = true
        }
    }

    private class MipTrackingRenderer(initialMipSkip: Int) : NoopRenderer() {
        override var textureMipSkip: Int = initialMipSkip
    }

    private class TrackedMesh : Mesh {
        override val format = VertexFormat.PositionNormalColor
        override val sizeBytes = 0L
        override fun destroy() = Unit
    }

    private class TrackedMaterial(val uploadedMipSkip: Int) : Material {
        var destroyCount = 0
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() {
            destroyCount++
        }
    }

    private suspend fun readyRuntime(renderer: NoopRenderer, library: SceneAssetLibrary): SceneAppLifecycleRuntime =
        SceneAppLifecycleRuntime(
            SceneAppSpec(
                sceneName = null,
                systems = emptyList(),
                scenePopulationBlock = {},
                renderableFactory = { request -> library.resolve(this, request) },
                assetLibraryFactory = { library },
                updateBlock = { _, _ -> },
                ui = null,
                onReadyBlock = {},
                onDisposeBlock = {},
                serviceRegistrations = emptyList(),
                infrastructureSystemsFactory = { emptyList() },
            ),
        ).also {
            it.initialize(NoServices)
            it.ready(renderer)
        }

    private object NoServices : AppServiceLookup {
        override fun <T : Any> service(type: KClass<T>): T? = null
    }
}
