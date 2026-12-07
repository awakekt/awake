/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.di.get
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.platform.dsl.AppServiceLookup
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.testing.NoopRenderer
import com.awakekt.awake.scene.binding.SceneComponentResolver
import com.awakekt.awake.scene.binding.SceneResolutionContext
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.scene.core.Name
import com.awakekt.awake.scene.core.transform.SceneSpinControl
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.document.SceneComponent
import com.awakekt.awake.scene.document.SceneCustomComponent
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.document.SceneTransform
import com.awakekt.awake.scene.document.SceneVec3
import com.awakekt.awake.scene.rendering.Camera
import com.awakekt.awake.scene.rendering.camera.SceneCamera
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneMeshRenderer
import com.awakekt.awake.scene.runtime.session.SceneBridge
import com.awakekt.awake.scene.runtime.session.SceneBridgeHandle
import com.awakekt.awake.scene.runtime.session.SceneBridgeRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Verifies [EmbeddedScene], [EmbeddedSceneSpec], and [EmbeddedSceneHost] lifecycle guarantees:
 * isolated worlds, phased scheduling, reverse [AutoCloseable] disposal, async prewarm settlement,
 * dead-node pruning, error isolation, cancellation propagation, and [SceneSession.container] wiring.
 */
class EmbeddedSceneTest {
    private data class Badge(val label: String)

    private object BadgeResolver : SceneComponentResolver {
        override fun canResolve(component: SceneComponent): Boolean =
            component is SceneCustomComponent && component.type == "badge"

        override fun attach(
            world: World,
            entity: Entity,
            component: SceneComponent,
            context: SceneResolutionContext,
        ) {
            val custom = component as SceneCustomComponent
            world.add(entity, Badge(custom.payload.jsonPrimitive.content))
        }
    }

    private class RecordingSystem(
        private val label: String,
        private val log: MutableList<String>,
    ) : System,
        AutoCloseable {
        override fun update(world: World, delta: Float) {
            log += "tick:$label"
        }

        override fun close() {
            log += "close:$label"
        }
    }

    private class FakeMesh(
        private val name: String = "mesh",
        private val destroyedLog: MutableList<String>? = null,
    ) : Mesh {
        override val format = VertexFormat.PositionNormalColor
        override val sizeBytes = 64L

        override fun destroy() {
            destroyedLog?.add(name)
        }
    }

    private object FakeMaterial : Material {
        override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
        override fun destroy() = Unit
    }

    private class DeferredModelResolver(private val modelName: String) : SceneAssetResolver {
        val loads = mutableListOf<FakeMeshLoad>()
        var loaded = false

        override fun canResolveMesh(name: String): Boolean = name == modelName

        override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh? =
            if (loaded) FakeMesh(name) else null

        override fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? =
            if (loaded) null else FakeMeshLoad().also { loads += it }
    }

    private class FakeMeshLoad : SceneMeshLoad {
        var done = false
        override var failure: Throwable? = null
        var closed = false

        override fun poll(): Boolean = done

        override fun close() {
            closed = true
        }
    }

    private object NoServices : AppServiceLookup {
        override fun <T : Any> service(type: KClass<T>): T? = null
    }

    @Test
    fun headlessEmbeddedSceneCreatesCameraLensCustomComponentsAndStandard3dTransforms() {
        val invalidated = mutableListOf<Entity>()
        val scene = EmbeddedScene.headless(onInvalidateViews = { camera, _ -> invalidated += camera }) {
            componentResolvers(BadgeResolver)
            camera(
                SceneCamera(eye = SceneVec3(0f, 1.5f, 4f), center = SceneVec3(0f, 1f, 0f)),
                name = "PreviewCamera",
            )
            systems { standard3dPresentation() }
        }

        val camera = assertNotNull(scene.camera)
        assertEquals("PreviewCamera", scene.world.get<Name>(camera)?.value)
        assertEquals(Vec3f(0f, 1.5f, 4f), assertNotNull(scene.lens).eye)
        assertNotNull(scene.world.get<Camera>(camera))

        val node = SceneNode(
            name = "Lantern",
            transform = SceneTransform(position = SceneVec3(2f, 3f, -1f)),
            components = listOf(
                SceneCustomComponent("badge", JsonPrimitive("harbor")),
                SceneSpinControl(radians = 1.25f),
            ),
        )
        val spawned = scene.spawn(node)
        assertEquals("harbor", scene.world.get<Badge>(spawned.root)?.label)

        scene.advance(1f / 60f)

        val transform = assertNotNull(scene.world.get<Transform>(spawned.root))
        assertEquals(1.25f, transform.rotation.y, 1e-4f)
        assertEquals(2f, transform.worldMatrix.m03, 1e-4f)
        assertEquals(3f, transform.worldMatrix.m13, 1e-4f)
        assertEquals(-1f, transform.worldMatrix.m23, 1e-4f)
        assertEquals(listOf(camera), invalidated)

        scene.close()
        assertTrue(scene.isClosed)
        assertFalse(scene.world.isAlive(camera))
        assertNull(scene.lens)
    }

    @Test
    fun scheduleRunsPhasesInOrderAndClosesAutoCloseableSystemsInReverseOrder() {
        val log = mutableListOf<String>()
        val scene = EmbeddedScene.headless {
            systems {
                fixed(RecordingSystem("fixed", log))
                preAnimation(RecordingSystem("preAnim", log))
                frame(RecordingSystem("frameA", log))
                frame(RecordingSystem("frameB", log))
            }
        }

        scene.advance(1f / 60f)
        assertEquals(listOf("tick:fixed", "tick:preAnim", "tick:frameA", "tick:frameB"), log)

        log.clear()
        scene.close()
        assertEquals(listOf("close:frameB", "close:frameA", "close:preAnim", "close:fixed"), log)

        log.clear()
        scene.close()
        scene.advance(1f / 60f)
        assertTrue(log.isEmpty())
        assertFailsWith<IllegalStateException> { scene.spawn(SceneNode(name = "AfterClose")) }
    }

    @Test
    fun deadNodesArePrunedAndTrackedNodesDespawnInReverseOrderOnClose() {
        val destroyedMeshes = mutableListOf<String>()
        val library = SceneAssetLibrary(
            meshFactories = mapOf(
                "first" to { FakeMesh("first", destroyedMeshes) },
                "second" to { FakeMesh("second", destroyedMeshes) },
            ),
            materialFactories = mapOf("lit" to { FakeMaterial }),
            rendererFactories = emptyMap(),
        )
        val runtime = runtimeWithLibrary(library)
        val scene = runtime.createEmbeddedScene {
            systems {
                frame(
                    object : System {
                        override fun update(world: World, delta: Float) {
                            var doomed: Entity? = null
                            world.queryEach<Name> { entity, name ->
                                if (name.value == "Ephemeral") doomed = entity
                            }
                            doomed?.let(world::destroy)
                        }
                    },
                )
            }
        }

        val killedBefore = scene.spawn(SceneNode(name = "KilledBefore"))
        val ephemeral = scene.spawn(SceneNode(name = "Ephemeral"))
        val first = scene.spawn(SceneNode(name = "First", components = listOf(SceneMeshRenderer("first", "lit"))))
        val second = scene.spawn(SceneNode(name = "Second", components = listOf(SceneMeshRenderer("second", "lit"))))
        library.runPrewarms()

        scene.world.destroy(killedBefore.root)
        scene.advance(1f / 60f)

        assertEquals(listOf(first, second), scene.spawnedNodes)
        assertFalse(scene.world.isAlive(killedBefore.root))
        assertFalse(scene.world.isAlive(ephemeral.root))

        scene.close()
        assertTrue(scene.spawnedNodes.isEmpty())
        assertEquals(listOf("second", "first"), destroyedMeshes, "tracked nodes despawn in reverse spawn order")
    }

    @Test
    fun asyncPrewarmSettlesInAdvanceFiresOnAttachedAndTransitionsRefCountsCleanly() {
        val resolver = DeferredModelResolver("models/sloop.glb")
        val library = SceneAssetLibrary(
            meshFactories = emptyMap(),
            materialFactories = mapOf("lit" to { FakeMaterial }),
            rendererFactories = emptyMap(),
            dynamicResolvers = listOf(resolver),
        )
        val runtime = runtimeWithLibrary(library)
        val scene = runtime.createEmbeddedScene { camera(SceneCamera()) }

        val attachedBatches = mutableListOf<List<Entity>>()
        val sloopNode = SceneNode(
            name = "Sloop",
            components = listOf(SceneMeshRenderer(mesh = "models/sloop.glb", material = "lit")),
        )
        val spawned = scene.spawn(sloopNode) { _, entities -> attachedBatches += entities }

        assertTrue(scene.isLoading)
        assertEquals(1, scene.pendingCount)
        assertNull(scene.world.get<MeshRenderer>(spawned.root))

        library.runPrewarms()
        scene.advance(1f / 60f)
        assertTrue(scene.isLoading)

        resolver.loads.single().done = true
        resolver.loaded = true
        library.runPrewarms()
        scene.advance(1f / 60f)

        assertFalse(scene.isLoading)
        assertEquals(0, scene.pendingCount)
        assertNotNull(scene.world.get<MeshRenderer>(spawned.root))
        assertNull(runtime.world.get<MeshRenderer>(spawned.root))
        assertEquals(listOf(listOf(spawned.root)), attachedBatches)
        assertEquals(1, library.meshHolderCount("models/sloop.glb"))

        val warmBatches = mutableListOf<List<Entity>>()
        val second = scene.spawn(sloopNode) { _, entities -> warmBatches += entities }
        assertFalse(scene.isLoading)
        assertEquals(listOf(listOf(second.root)), warmBatches)
        assertEquals(2, library.meshHolderCount("models/sloop.glb"))

        scene.close()
        assertEquals(0, library.meshHolderCount("models/sloop.glb"))
    }

    @Test
    fun despawnAndCloseCancelPendingPrewarmsAndReleaseAssetLibraryHolds() {
        val resolver = DeferredModelResolver("models/beacon.glb")
        val library = SceneAssetLibrary(
            meshFactories = emptyMap(),
            materialFactories = mapOf("lit" to { FakeMaterial }),
            rendererFactories = emptyMap(),
            dynamicResolvers = listOf(resolver),
        )
        val runtime = runtimeWithLibrary(library)
        val scene = runtime.createEmbeddedScene()
        val node = SceneNode(
            name = "Beacon",
            components = listOf(SceneMeshRenderer(mesh = "models/beacon.glb", material = "lit")),
        )

        val first = scene.spawn(node)
        library.runPrewarms()
        assertEquals(1, scene.pendingCount)

        scene.despawn(first)
        assertEquals(0, scene.pendingCount)
        assertTrue(resolver.loads.first().closed)
        assertFalse(scene.world.isAlive(first.root))

        val second = scene.spawn(node)
        library.runPrewarms()
        assertEquals(1, scene.pendingCount)

        scene.close()
        assertEquals(0, scene.pendingCount)
        assertTrue(resolver.loads.last().closed)
        assertFalse(scene.world.isAlive(second.root))
        assertEquals(0, library.meshHolderCount("models/beacon.glb"))
    }

    @Test
    fun settlementIsolatesNonCancellationErrorsAndAllowsSiblingsToAttach() {
        val library = SceneAssetLibrary(
            meshFactories = mapOf("good" to { FakeMesh() }),
            materialFactories = mapOf("lit" to { FakeMaterial }),
            rendererFactories = emptyMap(),
        )
        val runtime = runtimeWithCustomFactory(library) { request ->
            if (request.meshRenderer.mesh == "broken") throw IllegalStateException("corrupt mesh")
            library.resolve(this, request)
        }
        val scene = runtime.createEmbeddedScene()
        val mixed = SceneNode(
            name = "Group",
            children = listOf(
                SceneNode(name = "Bad", components = listOf(SceneMeshRenderer(mesh = "broken", material = "lit"))),
                SceneNode(name = "Good", components = listOf(SceneMeshRenderer(mesh = "good", material = "lit"))),
            ),
        )
        val attached = mutableListOf<Entity>()
        val spawned = scene.spawn(mixed) { _, entities -> attached += entities }
        library.runPrewarms()
        scene.advance(1f / 60f)

        val goodEntity = spawned.entities[2]
        assertEquals(listOf(goodEntity), attached)
        assertNotNull(scene.world.get<MeshRenderer>(goodEntity))
        assertFalse(scene.isLoading)
        scene.close()
    }

    @Test
    fun settlementRethrowsCancellationExceptionAndStillClosesPrewarm() {
        val library = SceneAssetLibrary(
            meshFactories = emptyMap(),
            materialFactories = mapOf("lit" to { FakeMaterial }),
            rendererFactories = emptyMap(),
        )
        val runtime = runtimeWithCustomFactory(library) {
            throw CancellationException("cancelled during attach")
        }
        val scene = runtime.createEmbeddedScene()
        scene.spawn(SceneNode(name = "Cancelled", components = listOf(SceneMeshRenderer("missing", "lit"))))
        library.runPrewarms()

        assertFailsWith<CancellationException> { scene.advance(1f / 60f) }
        assertFalse(scene.isLoading)
        assertEquals(0, scene.pendingCount)
        scene.close()
    }

    @Test
    fun sceneSessionContainerAutomaticallyRegistersEmbeddedSceneHostForDiAndBridges() = runTest {
        class PreviewController(val host: EmbeddedSceneHost)
        val bridgeHandle = SceneBridgeHandle<SceneBridge>()
        var bridgeHost: EmbeddedSceneHost? = null
        var bridgeScene: EmbeddedScene? = null

        val spec = emptySpec().apply {
            diConfigurators = listOf { _ -> singleton { PreviewController(get()) } }
            bridgeRegistrations = listOf(
                SceneBridgeRegistration(bridgeHandle) {
                    val resolved = session.container.get<EmbeddedSceneHost>()
                    bridgeHost = resolved
                    val embedded = resolved.create { camera(SceneCamera()) }
                    bridgeScene = embedded
                    object : SceneBridge {
                        override fun afterAdvance(world: World, delta: Float) = embedded.advance(delta)
                        override fun close() = embedded.close()
                    }
                },
            )
        }
        val runtime = SceneAppLifecycleRuntime(spec).apply { initialize(NoServices) }

        val containerHost = runtime.session.container.get<EmbeddedSceneHost>()
        assertSame(runtime.embeddedScenes, containerHost)
        assertSame(runtime.embeddedScenes, runtime.session.container.get<PreviewController>().host)

        val renderer = NoopRenderer()
        runtime.ready(renderer)
        assertSame(runtime.embeddedScenes, bridgeHost)
        assertSame(renderer, containerHost.renderer)
        val activeBridgeScene = assertNotNull(bridgeScene)
        assertFalse(activeBridgeScene.isClosed)

        runtime.dispose()
        assertTrue(activeBridgeScene.isClosed)
    }

    @Test
    fun userDiCanOverrideDefaultEmbeddedSceneHostBinding() {
        val customHost = object : EmbeddedSceneHost {
            override val renderer: Renderer = NoopRenderer()
            override fun prewarm(node: SceneNode): ScenePrewarm = error("unused")
            override fun canvasViews(world: World): CanvasViews = CanvasViews { _, _, _, _ -> null }
            override fun invalidateCanvasViews(camera: Entity, world: World) = Unit
            override fun create(configure: EmbeddedSceneSpec.() -> Unit): EmbeddedScene =
                EmbeddedScene.headless(configure = configure)
        }
        val spec = emptySpec().apply {
            diConfigurators = listOf { _ -> instance<EmbeddedSceneHost>(customHost) }
        }
        val runtime = SceneAppLifecycleRuntime(spec).apply { initialize(NoServices) }
        assertSame(customHost, runtime.session.container.get<EmbeddedSceneHost>())
        runtime.dispose()
    }

    private fun emptySpec(): SceneAppSpec = SceneAppSpec(
        sceneName = "embedded-test",
        systems = emptyList(),
        scenePopulationBlock = {},
        renderableFactory = { MeshRenderer(FakeMesh(), FakeMaterial) },
        assetLibraryFactory = null,
        updateBlock = { _, _ -> },
        ui = null,
        onReadyBlock = {},
        onDisposeBlock = {},
        serviceRegistrations = emptyList(),
        infrastructureSystemsFactory = { emptyList() },
    )

    private fun runtimeWithLibrary(library: SceneAssetLibrary): SceneAppLifecycleRuntime =
        runtimeWithCustomFactory(library) { request -> library.resolve(this, request) }

    private fun runtimeWithCustomFactory(
        library: SceneAssetLibrary,
        factory: SceneRenderableFactory,
    ): SceneAppLifecycleRuntime = SceneAppLifecycleRuntime(
        SceneAppSpec(
            sceneName = "embedded-prewarm-test",
            systems = emptyList(),
            scenePopulationBlock = {},
            renderableFactory = factory,
            assetLibraryFactory = { library },
            updateBlock = { _, _ -> },
            ui = null,
            onReadyBlock = {},
            onDisposeBlock = {},
            serviceRegistrations = emptyList(),
            infrastructureSystemsFactory = { emptyList() },
        ),
    ).apply { initialize(NoServices) }
}
