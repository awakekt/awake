/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.toVec3
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.scene.core.Name
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.core.transform.TransformSystem
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.rendering.Camera
import com.awakekt.awake.scene.rendering.camera.CameraBinding
import com.awakekt.awake.scene.rendering.camera.SceneCamera
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import com.awakekt.awake.scene.runtime.schedule.SceneSchedule

/**
 * Lightweight isolated secondary 3D scene that owns its own [World], [SceneSchedule],
 * [SceneComponentRegistry], tracked [SpawnedNode] list, and optional default [camera], while
 * sharing the host runtime's GPU renderer, asset library, async prewarm queue, and offscreen
 * [CanvasViews].
 *
 * Designed for 3D character previews, item turntables, portraits, and inspector viewports embedded
 * inside Compose UI via [SceneViewport] and [rememberEmbeddedScene]. Call [advance] each frame
 * while visible and [close] when done to cancel pending prewarms, despawn tracked nodes in reverse
 * order, and dispose [AutoCloseable] systems cleanly.
 */
class EmbeddedScene internal constructor(
    private val backend: EmbeddedSceneBackend,
    spec: EmbeddedSceneSpec,
) : AutoCloseable {
    /** Isolated ECS [World] owned by this embedded scene. */
    val world: World = World()

    /** Component registry used to instantiate nodes spawned into [world]. */
    val componentRegistry: SceneComponentRegistry = buildComponentRegistry(spec)

    /** Phased ECS schedule stepped by [advance] and disposed automatically on [close]. */
    val schedule: SceneSchedule = buildSchedule(spec, backend.hasRenderer)

    /** Default camera entity spawned from [EmbeddedSceneSpec.camera], or `null` if unconfigured. */
    val camera: Entity? = spec.defaultCamera?.let { createCameraEntity(world, it, spec.defaultCameraName) }

    /** Offscreen [CanvasViews] handle rendering cameras in [world] through the host renderer. */
    val views: CanvasViews = backend.canvasViews(world)

    private val trackedNodes = mutableListOf<SpawnedNode>()
    private val pendingPrewarms = mutableListOf<PendingPrewarm>()
    private val settledCallbacks = mutableListOf<SettledAttachment>()
    private var closed = false

    /** Live [Lens] of [camera], or `null` when no default camera entity or [Camera] component exists. */
    val lens: Lens?
        get() = camera?.let { world.get<Camera>(it)?.lens }

    /** Snapshot of currently tracked [SpawnedNode] instances in spawn order. */
    val spawnedNodes: List<SpawnedNode>
        get() = trackedNodes.toList()

    /** Number of spawned nodes currently waiting for async prewarm settlement. */
    val pendingCount: Int
        get() = pendingPrewarms.size

    /** Whether at least one spawned node is still waiting for async prewarm settlement. */
    val isLoading: Boolean
        get() = pendingPrewarms.isNotEmpty()

    /** Whether [close] has been invoked on this embedded scene. */
    val isClosed: Boolean
        get() = closed

    /**
     * Instantiates [node] into [world] using [componentRegistry] and automatically starts async
     * asset prewarming when any renderable or auxiliary asset is not yet ready.
     *
     * Renderables already built in the host asset library attach immediately; deferred renderables
     * settle inside [advance] once their prewarm becomes ready. [onAttached] is invoked with the
     * spawned node and each batch of entities that received a [MeshRenderer].
     *
     * @param node Declarative scene node hierarchy to spawn.
     * @param onAttached Optional callback notified when renderables attach to spawned entities.
     * @return Handle representing the spawned hierarchy in [world].
     */
    fun spawn(
        node: SceneNode,
        onAttached: ((SpawnedNode, List<Entity>) -> Unit)? = null,
    ): SpawnedNode {
        check(!closed) { "Cannot spawn into a closed EmbeddedScene." }
        val refs = node.assetReferences()
        val attachedNow = mutableListOf<Entity>()
        val spawned = backend.spawn(node, world, componentRegistry) { request ->
            backend.canAttachImmediately(request).also { accepted ->
                if (accepted) attachedNow += request.entity
            }
        }
        trackedNodes += spawned
        if (spawned.unattachedRenderables.isNotEmpty() || refs.hasNonRenderableAssets()) {
            val prewarm = startPrewarmOrCleanup(node, spawned)
            if (prewarm != null) {
                if (prewarm.isReady) {
                    attachedNow += settlePrewarmImmediately(spawned, prewarm)
                } else {
                    pendingPrewarms += PendingPrewarm(spawned, prewarm, onAttached)
                }
            }
        }
        if (attachedNow.isNotEmpty()) {
            invalidateViews()
            onAttached?.invoke(spawned, attachedNow)
        }
        return spawned
    }

    /**
     * Advances this embedded scene by [delta] seconds: prunes destroyed nodes, settles ready async
     * prewarms and attaches their renderers (re-throwing [kotlinx.coroutines.CancellationException]),
     * steps [schedule], and invalidates [camera] offscreen views.
     *
     * No-op once [close]d.
     */
    fun advance(delta: Float) {
        if (closed) return
        pruneDeadNodes()
        settlePendingPrewarms()
        if (closed) return
        schedule.update(world, delta)
        pruneDeadNodes()
        invalidateViews()
    }

    /**
     * Cancels any pending prewarm for [node], removes it from tracking, despawns its entities and
     * releases asset-library holds, and invalidates offscreen views.
     */
    fun despawn(node: SpawnedNode) {
        cancelPendingPrewarmsFor(pendingPrewarms, node)
        trackedNodes.remove(node)
        node.despawn()
        invalidateViews()
    }

    /**
     * Cancels all pending prewarms and despawns every tracked [SpawnedNode] in reverse spawn order
     * while keeping [camera], manually added entities, and [schedule] active.
     */
    fun despawnAll() {
        val prewarmError = closeAllPendingPrewarms(pendingPrewarms, null)
        val despawnError = despawnAllTracked(trackedNodes, prewarmError)
        invalidateViews()
        despawnError?.let { throw it }
    }

    /**
     * Requests a redraw for [com.awakekt.awake.ui.canvas.CanvasViewRefresh.OnRequest] views
     * showing [targetCamera] in [world].
     */
    fun invalidateViews(targetCamera: Entity? = camera) {
        if (closed || targetCamera == null) return
        backend.invalidateCanvasViews(targetCamera, world)
    }

    /**
     * Cancels all pending prewarms, despawns tracked [SpawnedNode]s in reverse order, disposes
     * [schedule] (closing owned [AutoCloseable] systems in reverse order), and clears [world].
     *
     * Idempotent when called more than once.
     */
    override fun close() {
        if (closed) return
        closed = true
        var failure: Throwable? = null
        failure = closeAllPendingPrewarms(pendingPrewarms, failure)
        failure = despawnAllTracked(trackedNodes, failure)
        failure = runSafely(failure) { schedule.dispose() }
        world.clear()
        camera?.let { backend.invalidateCanvasViews(it, world) }
        failure?.let { throw it }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startPrewarmOrCleanup(node: SceneNode, spawned: SpawnedNode): EmbeddedPrewarmHandle? =
        try {
            backend.startPrewarm(node)
        } catch (failure: Throwable) {
            trackedNodes.remove(spawned)
            spawned.despawn()
            throw failure
        }

    private fun pruneDeadNodes() {
        var index = trackedNodes.size - 1
        while (index >= 0) {
            val node = trackedNodes[index]
            if (node.isDespawned || !world.isAlive(node.root)) {
                trackedNodes.removeAt(index)
                cancelPendingPrewarmsFor(pendingPrewarms, node)
                node.despawn()
            }
            index -= 1
        }
    }

    private fun settlePendingPrewarms() {
        settledCallbacks.clear()
        try {
            var index = 0
            while (index < pendingPrewarms.size) {
                val entry = pendingPrewarms[index]
                when {
                    entry.node.isDespawned || !world.isAlive(entry.node.root) -> {
                        pendingPrewarms.removeAt(index)
                        entry.prewarm.close()
                    }
                    entry.prewarm.isReady -> {
                        pendingPrewarms.removeAt(index)
                        val attached = settlePrewarmImmediately(entry.node, entry.prewarm)
                        if (attached.isNotEmpty() && entry.onAttached != null) {
                            settledCallbacks += SettledAttachment(entry.node, attached, entry.onAttached)
                        }
                    }
                    else -> index += 1
                }
            }
            var callbackIndex = 0
            while (callbackIndex < settledCallbacks.size && !closed) {
                val settled = settledCallbacks[callbackIndex]
                settled.onAttached(settled.node, settled.entities)
                callbackIndex += 1
            }
        } finally {
            settledCallbacks.clear()
        }
    }

    /** Factory methods for creating standalone [EmbeddedScene] instances without a GPU renderer. */
    companion object {
        private val NoopCanvasViews = CanvasViews { _, _, _, _ -> null }

        /**
         * Creates a standalone headless [EmbeddedScene] without requiring a GPU
         * [com.awakekt.awake.render.renderer.Renderer] or parent [SceneAppLifecycleRuntime].
         *
         * Intended for pure JVM tests and non-rendering simulations. Optional [renderableFactory],
         * [canvasViews], and [onInvalidateViews] hooks allow tests to verify renderer attachment
         * and offscreen viewport invalidation.
         */
        fun headless(
            renderableFactory: ((SceneRenderableRequest) -> MeshRenderer)? = null,
            canvasViews: CanvasViews = NoopCanvasViews,
            onInvalidateViews: (camera: Entity, world: World) -> Unit = { _, _ -> },
            configure: EmbeddedSceneSpec.() -> Unit = {},
        ): EmbeddedScene {
            val spec = EmbeddedSceneSpec().apply(configure)
            val backend = HeadlessEmbeddedSceneBackend(renderableFactory, canvasViews, onInvalidateViews)
            return EmbeddedScene(backend, spec)
        }
    }
}

private class PendingPrewarm(
    val node: SpawnedNode,
    val prewarm: EmbeddedPrewarmHandle,
    val onAttached: ((SpawnedNode, List<Entity>) -> Unit)?,
)

private class SettledAttachment(
    val node: SpawnedNode,
    val entities: List<Entity>,
    val onAttached: (SpawnedNode, List<Entity>) -> Unit,
)

private fun buildComponentRegistry(spec: EmbeddedSceneSpec): SceneComponentRegistry {
    DefaultSceneComponentResolvers.install()
    val registry = SceneComponentRegistry(
        resolvers = spec.extraResolvers,
        bindings = spec.extraBindings,
    )
    for (index in spec.extraModules.indices) {
        registry.register(spec.extraModules[index])
    }
    return registry
}

private fun buildSchedule(spec: EmbeddedSceneSpec, hasRenderer: Boolean): SceneSchedule {
    val entries = spec.systemsSpec.entries.map { entry ->
        SceneSchedule.StandaloneEntry(entry.phase, entry.name, entry.factory(hasRenderer))
    }
    val hasTransformSystem = entries.any { it.system is TransformSystem }
    val infrastructure = if (hasTransformSystem) {
        emptyList()
    } else {
        listOf("TransformSystem" to TransformSystem())
    }
    return SceneSchedule(
        entries = entries,
        infrastructure = infrastructure,
        maxFixedStepsPerFrame = spec.maxFixedStepsPerFrame,
    )
}

private fun createCameraEntity(world: World, camera: SceneCamera, name: String): Entity =
    world.create().also { entity ->
        world.add(entity, Name(name))
        world.add(entity, Transform(position = camera.eye.toVec3()))
        world.add(entity, with(CameraBinding) { camera.toComponent() })
    }

private fun SceneAssetReferences.hasNonRenderableAssets(): Boolean =
    textures.isNotEmpty() || audioClips.isNotEmpty() || particleTextures.isNotEmpty()

private fun settlePrewarmImmediately(spawned: SpawnedNode, prewarm: EmbeddedPrewarmHandle): List<Entity> =
    try {
        spawned.attachRenderersIsolated({ true }) { request, failure ->
            logAttachFailure(request, failure)
        }
    } finally {
        prewarm.close()
    }

private fun cancelPendingPrewarmsFor(pending: MutableList<PendingPrewarm>, node: SpawnedNode) {
    var index = pending.size - 1
    while (index >= 0) {
        if (pending[index].node === node) {
            pending.removeAt(index).prewarm.close()
        }
        index -= 1
    }
}

private fun closeAllPendingPrewarms(pending: MutableList<PendingPrewarm>, initialError: Throwable?): Throwable? {
    var failure = initialError
    var index = pending.size - 1
    while (index >= 0) {
        failure = closeSafely(pending.removeAt(index).prewarm, failure)
        index -= 1
    }
    return failure
}

private fun despawnAllTracked(tracked: MutableList<SpawnedNode>, initialError: Throwable?): Throwable? {
    var failure = initialError
    var index = tracked.size - 1
    while (index >= 0) {
        val node = tracked.removeAt(index)
        failure = runSafely(failure) { node.despawn() }
        index -= 1
    }
    return failure
}

private fun logAttachFailure(request: SceneRenderableRequest, failure: Exception) {
    log.error(failure) {
        "Failed to attach embedded renderable '${request.meshRenderer.mesh}' + '${request.meshRenderer.material}': ${failure.message}"
    }
}

private fun closeSafely(resource: AutoCloseable, existingError: Throwable?): Throwable? =
    runSafely(existingError) { resource.close() }

@Suppress("TooGenericExceptionCaught")
private inline fun runSafely(existingError: Throwable?, block: () -> Unit): Throwable? =
    try {
        block()
        existingError
    } catch (error: Throwable) {
        if (existingError == null) {
            error
        } else {
            existingError.addSuppressed(error)
            existingError
        }
    }

private val log = Logger("embedded-scene")
