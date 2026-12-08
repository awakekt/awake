/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.ecs.componentStore
import com.awakekt.awake.ecs.componentType
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.mesh.DetailPin
import com.awakekt.awake.scene.rendering.mesh.SceneMeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlinx.coroutines.runBlocking
import kotlin.reflect.KClass
import kotlin.test.Test

/**
 * Proves [SceneAssetLibrary.syncDetailPinMaterials] allocates zero bytes per frame in steady state,
 * on High quality (`textureMipSkip = 0`), and during a full crowd scan when `DetailPin` changes.
 */
class SceneDetailPinMaterialAllocationTest {
    @Test
    fun syncDetailPinMaterialsAllocatesNothingOnSteadyFramesAndPinScans() = runBlocking {
        val library = SceneAssetLibrary(emptyMap(), emptyMap(), emptyMap(), dynamicResolvers = listOf(StaticResolver))
        val runtime = readyRuntime(library, mipSkip = 2)
        try {
            populateCrowd(runtime, library)

            // Steady-state frames on Mobile Low (textureMipSkip = 2) with 300 resolved entities + active pin.
            repeat(WARM_UP) { library.syncDetailPinMaterials(runtime) }
            assertAllocatesNothing(
                readAllocation(FRAMES) { repeat(FRAMES) { library.syncDetailPinMaterials(runtime) } },
                "steady-state syncDetailPinMaterials with 300 entities",
            )

            // Full scan triggered by bumping the DetailPin store revision across 300 resolved entities.
            // Mutate the pre-resolved ComponentStore directly so we measure syncDetailPinMaterials rather
            // than KClass / ECS type-lookup overhead from World.remove(entity, DetailPin::class).
            val marker = runtime.world.create()
            val pinStore = runtime.world.componentStore(componentType<DetailPin>())!!
            repeat(WARM_UP) {
                pinStore.add(marker, DetailPin)
                library.syncDetailPinMaterials(runtime)
                pinStore.remove(marker)
                library.syncDetailPinMaterials(runtime)
            }
            assertAllocatesNothing(
                readAllocation(FRAMES) {
                    repeat(FRAMES) {
                        pinStore.add(marker, DetailPin)
                        library.syncDetailPinMaterials(runtime)
                        pinStore.remove(marker)
                        library.syncDetailPinMaterials(runtime)
                    }
                },
                "pin-revision scan across 300 resolved entities",
            )

            // High-quality (textureMipSkip = 0) steady-state fast-path bailout.
            runtime.renderer.textureMipSkip = 0
            library.syncDetailPinMaterials(runtime)
            repeat(WARM_UP) { library.syncDetailPinMaterials(runtime) }
            assertAllocatesNothing(
                readAllocation(FRAMES) { repeat(FRAMES) { library.syncDetailPinMaterials(runtime) } },
                "high-quality steady-state syncDetailPinMaterials",
            )
        } finally {
            runtime.dispose()
        }
    }

    private fun populateCrowd(runtime: SceneAppLifecycleRuntime, library: SceneAssetLibrary) {
        val player = runtime.world.create().also {
            runtime.world.add(it, Transform())
            runtime.world.add(it, DetailPin)
        }
        val playerHat = runtime.world.create().also { runtime.world.add(it, Transform(parent = player)) }
        val hatReq = SceneRenderableRequest(playerHat, SceneMeshRenderer("hat.glb", "gltf-material:hat"))
        runtime.world.attachRenderable(hatReq, library.resolve(runtime, hatReq))

        repeat(CROWD) { index ->
            val npc = runtime.world.create().also { runtime.world.add(it, Transform()) }
            val req = SceneRenderableRequest(npc, SceneMeshRenderer("npc.glb", "gltf-material:npc-$index"))
            runtime.world.attachRenderable(req, library.resolve(runtime, req))
        }
    }

    private suspend fun readyRuntime(library: SceneAssetLibrary, mipSkip: Int): SceneAppLifecycleRuntime {
        val renderer = object : NoopRenderer() {
            override var textureMipSkip: Int = mipSkip
        }
        return SceneAppLifecycleRuntime(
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
    }

    private object StaticResolver : SceneAssetResolver {
        override fun canResolveMesh(name: String): Boolean = true
        override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh = StaticMesh
        override fun canResolveMaterial(name: String): Boolean = true
        override fun sharedMaterialKey(name: String): String = "digest:$name"
        override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material = StaticMaterial
    }

    private object StaticMesh : Mesh {
        override val format = VertexFormat.PositionNormalColor
        override val sizeBytes = 0L
        override fun destroy() = Unit
    }

    private object StaticMaterial : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }

    private object NoServices : AppServiceLookup {
        override fun <T : Any> service(type: KClass<T>): T? = null
    }

    private companion object {
        const val CROWD = 300
        const val WARM_UP = 50
        const val FRAMES = 200
    }
}
