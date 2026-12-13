/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.scene.core.Name
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.gltf.GltfAssetResolver
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneAssetLibrary
import com.awakekt.awake.scene.runtime.SceneMeshLoad
import com.awakekt.awake.scene.runtime.SpawnedNode
import com.awakekt.awake.scene.runtime.spawn
import kotlinx.coroutines.CoroutineScope

/**
 * Puts [node] into the running scene of [project], as [spawn] does, and starts its skinned glTF models
 * playing their first clip on a loop, as [runProject] starts the scene's own.
 *
 * A glTF model [project] has loaded, or a prewarm of the node (`prewarm(node)`) has, draws on the frame
 * the node spawns. One that hasn't loaded, such as an item picked at runtime that its scene never places
 * and nothing prewarmed, loads from the project's files off the frame thread, in the scene session's
 * coroutine scope, sharing a prewarm's load of it that is under way. The node is in the scene at once,
 * without that model's renderer, which is attached, and its clip started, on the first frame after the
 * model has loaded. A model loads once, however many nodes wait for it, and stays loaded while the
 * project plays, so the next node to draw it draws at once and shares its mesh, as a node drawing a model
 * the scene loaded does. A model that can't be loaded is logged as an error naming it, and the nodes
 * that waited for it stay in the scene without it.
 *
 * Call it on the frame thread of a scene that plays [project] with [runProject], which attaches what
 * has loaded. [SpawnedNode.despawn] takes the node out, whether its models have loaded or not, and a
 * switch to another of the project's scenes despawns it with the scene it joined.
 */
fun SceneAppLifecycleRuntime.spawn(project: LoadedProject, node: SceneNode): SpawnedNode {
    val models = project.spawnedModels
    val library = requireAssetLibrary()
    val spawned = spawn(node, project.spawnComponentRegistry()) { request -> !models.mustLoad(request, library, this) }
    startSkinnedAnimations(project.models, spawned.entities.toSet())
    models.load(spawned, session.coroutineScope)
    project.playing.track(spawned, world)
    return spawned
}

/**
 * The glTF models of spawned nodes that a project's scene didn't load. Each loads once, through
 * [GltfAssetResolver.loadModel], which reads it off the frame thread and shares a load already under way,
 * such as a prewarm's; [attachLoaded] polls those loads on the frame thread, where a finished one is
 * adopted into the project's resolver, and attaches the renderers that waited for it.
 *
 * At most [maxAttachesPerFrame] newly loaded models are adopted and uploaded to the GPU per frame
 * (reset each frame by [beginFrame]), so arriving in a dense streamed area spreads GPU mesh and
 * texture uploads smoothly across frames instead of stalling one frame. [close] stops waiting, which
 * cancels a load nothing else waits for.
 */
internal class SpawnedModels(
    private val models: GltfAssetResolver,
    private val maxAttachesPerFrame: Int = DEFAULT_MAX_ATTACHES_PER_FRAME,
) : AutoCloseable {
    init {
        require(maxAttachesPerFrame > 0) { "maxAttachesPerFrame must be positive, not $maxAttachesPerFrame." }
    }

    // Read and written on the frame thread only.
    private val loading = LinkedHashMap<String, SceneMeshLoad>()
    private val waitingByPath = HashMap<String, MutableList<SpawnedNode>>()
    private var attachedThisFrame = 0
    private var closed = false

    /** Resets the per-frame GPU attach budget at the start of a new frame. */
    fun beginFrame() {
        attachedThisFrame = 0
    }

    /**
     * Whether [request] draws a glTF model that can't be drawn now, so its renderer has to wait for a load: one
     * that isn't loaded yet, or one that was let go of once uploaded ([GltfAssetResolver.releaseAfterUpload]) whose
     * mesh or material the [library] no longer holds, which is made again from a read of the model.
     */
    fun mustLoad(
        request: SceneRenderableRequest,
        library: SceneAssetLibrary,
        runtime: SceneAppLifecycleRuntime? = null,
    ): Boolean {
        val mesh = request.meshRenderer.mesh
        return models.canResolveMesh(mesh) &&
            (!models.isPreloaded(models.modelPath(mesh)) || needsReleasedReload(request, library, runtime))
    }

    private fun needsReleasedReload(
        request: SceneRenderableRequest,
        library: SceneAssetLibrary,
        runtime: SceneAppLifecycleRuntime? = null,
    ): Boolean {
        val mesh = request.meshRenderer.mesh
        val material = request.meshRenderer.material
        val levelLetGo = models.meshLevels(mesh)?.meshes?.any { models.isMeshLetGo(it) && !library.isMeshBuilt(it) } == true
        val materialBuilt = if (runtime != null) library.isMaterialBuiltFor(runtime, request) else library.isMaterialBuilt(material)
        return models.canResolveMesh(mesh) && (
            (models.isMeshLetGo(mesh) && !library.isMeshBuilt(mesh)) ||
                levelLetGo ||
                (models.isMaterialLetGo(material) && !materialBuilt)
            )
    }

    /** Waits for the models [spawned] has no renderer for, starting, in [scope], each load not already under way. */
    fun load(spawned: SpawnedNode, scope: CoroutineScope) {
        if (closed) return
        val unattached = spawned.unattachedRenderables
        if (unattached.isEmpty()) return
        val paths = LinkedHashSet<String>(unattached.size)
        for (request in unattached) paths += modelOf(request)
        for (path in paths) {
            waitingByPath.getOrPut(path) { ArrayList() }.add(spawned)
            if (path !in loading) {
                loading[path] = models.loadModel(path, scope)
            }
        }
    }

    /**
     * On the frame thread: adopts up to [maxAttachesPerFrame] completed models this frame, attaches
     * the renderers that waited for each and starts their clips, and logs each model that failed.
     */
    fun attachLoaded(runtime: SceneAppLifecycleRuntime) {
        // Only while something loads and this frame still has upload budget.
        if (closed || loading.isEmpty() || attachedThisFrame >= maxAttachesPerFrame) return
        // Pairs, not entries: an entry reads through to the map, and on Kotlin/Wasm and Native reading one after
        // `loading -= path` has changed the map throws ConcurrentModificationException.
        for ((path, load) in loading.toList()) {
            if (attachedThisFrame >= maxAttachesPerFrame) break
            if (pollLoad(runtime, path, load)) {
                loading -= path
                load.close()
                val waiters = waitingByPath.remove(path).orEmpty()
                when (val failure = load.failure) {
                    null -> if (attach(runtime, path, waiters)) attachedThisFrame += 1
                    else -> giveUp(runtime, path, waiters, failure)
                }
            }
        }
    }

    // TooGenericExceptionCaught: one broken model load must not abort polling or attaching other models.
    @Suppress("TooGenericExceptionCaught")
    private fun pollLoad(runtime: SceneAppLifecycleRuntime, path: String, load: SceneMeshLoad): Boolean = try {
        load.poll()
    } catch (failure: Exception) {
        loading -= path
        try {
            load.close()
        } catch (_: Exception) {
            // Ignore secondary close errors after poll already failed.
        }
        val waiters = waitingByPath.remove(path).orEmpty()
        giveUp(runtime, path, waiters, failure)
        false
    }

    override fun close() {
        if (closed) return
        closed = true
        loading.values.forEach(SceneMeshLoad::close)
        loading.clear()
        waitingByPath.clear()
        attachedThisFrame = 0
    }

    // TooGenericExceptionCaught: one node that can't draw the model it loaded must not stop the frame.
    @Suppress("TooGenericExceptionCaught")
    private fun attach(runtime: SceneAppLifecycleRuntime, path: String, waiters: List<SpawnedNode>): Boolean {
        if (waiters.isEmpty()) return false
        val library = runtime.requireAssetLibrary()
        val attached = mutableSetOf<Entity>()
        val reload = ArrayList<SpawnedNode>()
        for (node in waiters) {
            try {
                // A prewarm earlier in this frame or an earlier waiter with a different mip-skip
                // (DetailPin = 0 vs unpinned = textureMipSkip) may have uploaded and let go of this
                // model's CPU copies; leave requests needing a fresh read queued for reload.
                attached += node.attachRenderers { request ->
                    modelOf(request) == path && !needsReleasedReload(request, library, runtime)
                }
                if (hasAliveUnattached(node, path)) reload += node
            } catch (failure: Exception) {
                log.error(failure) { "Spawned node ${node.label(runtime)} can't draw $path: ${failure.message}" }
            }
        }
        if (reload.isNotEmpty() && !closed) requeue(path, reload, runtime.session.coroutineScope)
        val anyAttached = attached.isNotEmpty()
        if (anyAttached) {
            try {
                runtime.startSkinnedAnimations(models, attached)
            } catch (failure: Exception) {
                log.error(failure) { "Failed to start skinned animations for $path: ${failure.message}" }
            }
        }
        return anyAttached
    }

    private fun hasAliveUnattached(node: SpawnedNode, path: String): Boolean =
        node.unattachedRenderables.any { modelOf(it) == path && node.world.isAlive(it.entity) }

    private fun requeue(path: String, nodes: List<SpawnedNode>, scope: CoroutineScope) {
        val bucket = waitingByPath.getOrPut(path) { ArrayList() }
        for (node in nodes) bucket.add(node)
        if (path !in loading) loading[path] = models.loadModel(path, scope)
    }

    private fun giveUp(runtime: SceneAppLifecycleRuntime, path: String, waiters: List<SpawnedNode>, failure: Throwable) {
        val nodes = waiters.filter { node -> node.unattachedRenderables.any { modelOf(it) == path } }
        log.error(failure) {
            val names = nodes.joinToString { it.label(runtime) }.ifEmpty { "none" }
            "Can't load $path from the project (${failure.message}), so the spawned nodes that wait for it draw without it: $names"
        }
    }

    private fun modelOf(request: SceneRenderableRequest): String = models.modelPath(request.meshRenderer.mesh)

    private fun SpawnedNode.label(runtime: SceneAppLifecycleRuntime): String =
        runtime.world.get<Name>(root)?.let { "'${it.value}'" } ?: "unnamed"

    companion object {
        /** Default cap on newly loaded glTF models uploaded and attached per frame. */
        const val DEFAULT_MAX_ATTACHES_PER_FRAME = 4
    }
}

private val log = Logger("project.spawn")
