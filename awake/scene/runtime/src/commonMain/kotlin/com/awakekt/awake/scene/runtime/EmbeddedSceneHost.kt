/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.renderableRequests
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import com.awakekt.awake.ui.canvas.CanvasElement

/**
 * Runtime host seam for creating and driving isolated [EmbeddedScene] instances that share a
 * parent scene's GPU [renderer], asset library, async prewarm queue, and offscreen [CanvasViews].
 *
 * Automatically registered as an instance binding in
 * [com.awakekt.awake.scene.runtime.session.SceneSession.container], allowing scene bridges,
 * scoped DI singletons, and Compose UI screens to resolve it cleanly without passing host handles
 * through ECS components.
 */
interface EmbeddedSceneHost {
    /** The active [Renderer] shared by embedded scenes created from this host. */
    val renderer: Renderer

    /** Starts asynchronously preparing assets referenced by [node] in the host's asset library. */
    fun prewarm(node: SceneNode): ScenePrewarm

    /** Returns the [CanvasViews] handle that renders offscreen camera views of [world]. */
    fun canvasViews(world: World): CanvasViews

    /**
     * Requests a redraw for [com.awakekt.awake.ui.canvas.CanvasViewRefresh.OnRequest] views
     * showing [camera] in [world].
     */
    fun invalidateCanvasViews(camera: Entity, world: World)

    /** Creates an isolated [EmbeddedScene] configured by [configure]. */
    fun create(configure: EmbeddedSceneSpec.() -> Unit = {}): EmbeddedScene
}

/**
 * Host factory for creating isolated [EmbeddedScene] instances sharing this runtime's
 * [SceneAppLifecycleRuntime.renderer], asset library, async prewarm queue, and offscreen
 * [SceneAppLifecycleRuntime.canvasViews].
 *
 * Automatically bound as [EmbeddedSceneHost] in
 * [com.awakekt.awake.scene.runtime.session.SceneSession.container] so scene bridges and Compose
 * UI can resolve it without threading runtime handles through ECS components.
 */
val SceneAppLifecycleRuntime.embeddedScenes: EmbeddedSceneHost
    get() = session.embeddedScenes ?: RuntimeEmbeddedSceneHost(this)

/**
 * Creates a new isolated [EmbeddedScene] hosted by this runtime's [SceneAppLifecycleRuntime.embeddedScenes].
 */
fun SceneAppLifecycleRuntime.createEmbeddedScene(
    configure: EmbeddedSceneSpec.() -> Unit = {},
): EmbeddedScene = embeddedScenes.create(configure)

internal interface EmbeddedPrewarmHandle : AutoCloseable {
    val isReady: Boolean
}

internal interface EmbeddedSceneBackend {
    val hasRenderer: Boolean
    fun canvasViews(world: World): CanvasViews
    fun invalidateCanvasViews(camera: Entity, world: World)
    fun canAttachImmediately(request: SceneRenderableRequest): Boolean
    fun spawn(
        node: SceneNode,
        world: World,
        componentRegistry: SceneComponentRegistry,
        attachNow: (SceneRenderableRequest) -> Boolean,
    ): SpawnedNode

    fun startPrewarm(node: SceneNode): EmbeddedPrewarmHandle?
}

internal class RuntimeEmbeddedSceneHost(
    private val runtime: SceneAppLifecycleRuntime,
) : EmbeddedSceneHost {
    override val renderer: Renderer
        get() = runtime.renderer

    override fun prewarm(node: SceneNode): ScenePrewarm = runtime.prewarm(node)

    override fun canvasViews(world: World): CanvasViews = runtime.canvasViews(world)

    override fun invalidateCanvasViews(camera: Entity, world: World) {
        runtime.invalidateCanvasViews(camera, world)
    }

    override fun create(configure: EmbeddedSceneSpec.() -> Unit): EmbeddedScene {
        val spec = EmbeddedSceneSpec().apply(configure)
        return EmbeddedScene(RuntimeEmbeddedSceneBackend(runtime), spec)
    }
}

private class RuntimePrewarmHandle(
    private val prewarm: ScenePrewarm,
) : EmbeddedPrewarmHandle {
    override val isReady: Boolean get() = prewarm.isReady

    override fun close() {
        prewarm.close()
    }
}

private class RuntimeEmbeddedSceneBackend(
    private val runtime: SceneAppLifecycleRuntime,
) : EmbeddedSceneBackend {
    override val hasRenderer: Boolean = true

    override fun canvasViews(world: World): CanvasViews = DeferredRuntimeCanvasViews(runtime, world)

    override fun invalidateCanvasViews(camera: Entity, world: World) {
        runtime.invalidateCanvasViews(camera, world)
    }

    override fun canAttachImmediately(request: SceneRenderableRequest): Boolean {
        val library = runtime.session.assetLibraryOrNull() ?: return true
        val key = SceneRenderableKey(request.meshRenderer.mesh, request.meshRenderer.material)
        return library.hasCustomRenderer(key) ||
            (library.isMeshBuilt(key.mesh) && library.isMaterialBuilt(key.material))
    }

    override fun spawn(
        node: SceneNode,
        world: World,
        componentRegistry: SceneComponentRegistry,
        attachNow: (SceneRenderableRequest) -> Boolean,
    ): SpawnedNode = runtime.spawn(node, world, componentRegistry, attachNow)

    override fun startPrewarm(node: SceneNode): EmbeddedPrewarmHandle? {
        runtime.session.assetLibraryOrNull() ?: return null
        return RuntimePrewarmHandle(runtime.prewarm(node))
    }
}

/**
 * Defers touching [SceneAppLifecycleRuntime.canvasViews] (which initializes offscreen view storage
 * against the active renderer) until the first draw, so embedded scenes can be constructed before
 * `ready(renderer)` (for example during eager DI wiring or headless tests).
 */
private class DeferredRuntimeCanvasViews(
    private val runtime: SceneAppLifecycleRuntime,
    private val world: World,
) : CanvasViews {
    private var resolved: CanvasViews? = null

    override fun texture(element: CanvasElement, camera: Entity, width: Int, height: Int): Any? {
        val delegate = resolved ?: runtime.canvasViews(world).also { resolved = it }
        return delegate.texture(element, camera, width, height)
    }
}

internal class HeadlessEmbeddedSceneBackend(
    private val renderableFactory: ((SceneRenderableRequest) -> MeshRenderer)?,
    private val views: CanvasViews,
    private val onInvalidateViews: (camera: Entity, world: World) -> Unit,
) : EmbeddedSceneBackend {
    override val hasRenderer: Boolean = renderableFactory != null

    override fun canvasViews(world: World): CanvasViews = views

    override fun invalidateCanvasViews(camera: Entity, world: World) {
        onInvalidateViews(camera, world)
    }

    override fun canAttachImmediately(request: SceneRenderableRequest): Boolean = renderableFactory != null

    override fun spawn(
        node: SceneNode,
        world: World,
        componentRegistry: SceneComponentRegistry,
        attachNow: (SceneRenderableRequest) -> Boolean,
    ): SpawnedNode {
        val scene = instantiateOrDiscard(node, world, componentRegistry)
        val factory = renderableFactory ?: return SpawnedNode(
            scene = scene,
            unattached = scene.renderableRequests,
            attachRequest = { _, _ -> },
            onDespawn = {},
        )
        val (now, later) = scene.renderableRequests.partition(attachNow)
        val spawned = SpawnedNode(
            scene = scene,
            unattached = later,
            attachRequest = { targetWorld, request -> targetWorld.attachRenderable(request, factory(request)) },
            onDespawn = {},
        )
        var attached = false
        try {
            now.forEach { request -> world.attachRenderable(request, factory(request)) }
            attached = true
        } finally {
            if (!attached) spawned.despawn()
        }
        return spawned
    }

    override fun startPrewarm(node: SceneNode): EmbeddedPrewarmHandle? = null
}
