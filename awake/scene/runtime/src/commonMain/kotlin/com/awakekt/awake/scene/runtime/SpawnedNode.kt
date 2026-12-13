/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.binding.Scene
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.SceneNodeInstance
import com.awakekt.awake.scene.binding.destroy
import com.awakekt.awake.scene.binding.renderableRequests
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import kotlinx.coroutines.CancellationException

/**
 * A node [spawn] put into a running scene, its own or a world the host passes it: its [root] and
 * every entity under it. [despawn] takes it out again.
 */
class SpawnedNode internal constructor(
    private val scene: Scene,
    unattached: List<SceneRenderableRequest> = emptyList(),
    private val attachRequest: (World, SceneRenderableRequest) -> Unit,
    private val onDespawn: (Scene) -> Unit,
) {
    internal constructor(
        runtime: SceneAppLifecycleRuntime,
        scene: Scene,
        unattached: List<SceneRenderableRequest> = emptyList(),
    ) : this(
        scene = scene,
        unattached = unattached,
        attachRequest = { targetWorld, request ->
            targetWorld.attachRenderable(request, runtime.spec.renderableFactory(runtime, request))
            runtime.noteRenderableAttached(targetWorld, request.entity)
        },
        onDespawn = { targetScene ->
            runtime.session.assetLibraryOrNull()?.let { library ->
                targetScene.renderableRequests.forEach(library::releaseRenderable)
            }
        },
    )

    /** The world this node's entities live in: the one [spawn] put it into. */
    val world: World get() = scene.world

    /** The spawned node's own entity. */
    val root: Entity get() = scene.roots.single().entity

    /** The node's entity and every child's, root first. */
    val entities: List<Entity> get() = buildList { scene.roots.forEach { addTree(it) } }

    private val waiting = unattached.toMutableList()

    /**
     * The node's renderable requests that have no renderer yet: those the [spawn] that takes
     * `attachNow` left off, less those [attachRenderers] has attached since. Empty once despawned.
     */
    val unattachedRenderables: List<SceneRenderableRequest> get() = waiting.toList()

    private var despawned = false

    internal val isDespawned: Boolean get() = despawned

    /**
     * Gives each of [unattachedRenderables] that [which] accepts its renderer, through the scene's
     * renderable factory as [spawn] gives the rest, once what it draws is ready, such as a model that
     * has loaded. A request whose entity is gone is dropped. Returns the entities that got a renderer:
     * none once the node is despawned.
     */
    fun attachRenderers(which: (SceneRenderableRequest) -> Boolean): List<Entity> {
        if (despawned || waiting.isEmpty()) return emptyList()
        val attached = mutableListOf<Entity>()
        val iterator = waiting.iterator()
        while (iterator.hasNext()) {
            val request = iterator.next()
            if (!which(request)) continue
            iterator.remove()
            if (world.isAlive(request.entity)) {
                attachRequest(world, request)
                attached += request.entity
            }
        }
        return attached
    }

    /**
     * Attaches matching [unattachedRenderables] with per-request isolation: non-cancellation
     * exceptions are reported to [onFailure] so sibling renderables still attach, while
     * [CancellationException] is always re-thrown.
     */
    internal fun attachRenderersIsolated(
        which: (SceneRenderableRequest) -> Boolean,
        onFailure: (SceneRenderableRequest, Exception) -> Unit,
    ): List<Entity> {
        if (despawned || waiting.isEmpty()) return emptyList()
        val attached = mutableListOf<Entity>()
        val iterator = waiting.iterator()
        while (iterator.hasNext()) {
            val request = iterator.next()
            if (!which(request)) continue
            iterator.remove()
            if (world.isAlive(request.entity)) {
                attachSingleIsolated(request, attached, onFailure)
            }
        }
        return attached
    }

    @Suppress("TooGenericExceptionCaught")
    private fun attachSingleIsolated(
        request: SceneRenderableRequest,
        attached: MutableList<Entity>,
        onFailure: (SceneRenderableRequest, Exception) -> Unit,
    ) {
        try {
            attachRequest(world, request)
            attached += request.entity
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            onFailure(request, failure)
        }
    }

    /**
     * Destroys the node's entities and releases what its renderers held in the scene's asset library,
     * as unloading a scene does: a mesh another entity still draws stays. Despawning twice is harmless.
     */
    fun despawn() {
        if (despawned) return
        despawned = true
        waiting.clear()
        onDespawn(scene)
        scene.destroy()
    }

    private fun MutableList<Entity>.addTree(node: SceneNodeInstance) {
        add(node.entity)
        node.children.forEach { addTree(it) }
    }
}

/**
 * Puts [node] and its children into the running scene, as loading the scene put the scene's own: their
 * components attached with [componentRegistry] on top of the globally registered ones, and their models
 * given renderers through the scene's asset library. Use it for whatever joins a scene after it loads:
 * a player arriving over the network, a monster a server spawns, a drop, a projectile.
 *
 * Place it with the node's own `transform`, or move its [SpawnedNode.root] after. A model the scene's
 * asset library can't resolve fails here, naming it, and leaves the world as it found it: the node's
 * entities are destroyed and what its renderers already held is released before the failure reaches
 * the caller. A node that fails as it is instantiated, such as a component binding that throws, leaves
 * no entity behind either. [SpawnedNode.despawn] takes the node out.
 */
fun SceneAppLifecycleRuntime.spawn(
    node: SceneNode,
    componentRegistry: SceneComponentRegistry = SceneComponentRegistry(),
): SpawnedNode = spawn(node, world, componentRegistry)

/**
 * [spawn], leaving off the renderer of each request [attachNow] turns down: the node and all its
 * components are in the world at once, and [SpawnedNode.attachRenderers] gives those requests their
 * renderers once what they draw is ready, such as a model still loading. The other requests get theirs
 * here, as [spawn] gives them.
 */
fun SceneAppLifecycleRuntime.spawn(
    node: SceneNode,
    componentRegistry: SceneComponentRegistry,
    attachNow: (SceneRenderableRequest) -> Boolean,
): SpawnedNode = spawn(node, world, componentRegistry, attachNow)

/**
 * [spawn] into [world] instead of this runtime's own: for a host that plays a scene in a world it
 * owns, such as an editor's Play mode. Renderers still resolve through this runtime's asset library
 * and resolvers, and [SpawnedNode.despawn] still releases them there; only where the node's entities
 * live is [world], not [SceneAppLifecycleRuntime.world].
 */
fun SceneAppLifecycleRuntime.spawn(
    node: SceneNode,
    world: World,
    componentRegistry: SceneComponentRegistry = SceneComponentRegistry(),
): SpawnedNode = spawn(node, world, componentRegistry) { true }

/**
 * [spawn] into [world], leaving off the renderer of each request [attachNow] turns down, as the
 * runtime-world [spawn] does.
 */
fun SceneAppLifecycleRuntime.spawn(
    node: SceneNode,
    world: World,
    componentRegistry: SceneComponentRegistry,
    attachNow: (SceneRenderableRequest) -> Boolean,
): SpawnedNode {
    val scene = instantiateOrDiscard(node, world, componentRegistry)
    val later = mutableListOf<SceneRenderableRequest>()
    // A renderer that fails to resolve takes the whole node out again, so no half-made node is left
    // behind with nothing to despawn it (#1410); the failure still reaches the caller. Checking
    // attachNow lazily per request ensures an earlier upload that releases CPU images causes a
    // sibling with a different target mip-skip to defer and reload rather than draw untextured.
    var attached = false
    try {
        for (request in scene.renderableRequests) {
            if (attachNow(request)) {
                world.attachRenderable(request, spec.renderableFactory(this, request))
                noteRenderableAttached(world, request.entity)
            } else {
                later += request
            }
        }
        attached = true
    } finally {
        if (!attached) {
            session.assetLibraryOrNull()?.let { library ->
                scene.renderableRequests.forEach(library::releaseRenderable)
            }
            scene.destroy()
        }
    }
    return SpawnedNode(this, scene, later)
}
