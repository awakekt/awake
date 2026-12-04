/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.io.AssetPath
import com.awakekt.awake.core.io.AssetSource
import com.awakekt.awake.core.localization.LocaleId
import com.awakekt.awake.core.localization.StringLayer
import com.awakekt.awake.core.localization.StringTableSource
import com.awakekt.awake.core.localization.Strings
import com.awakekt.awake.core.localization.systemLocale
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.project.AwakeProjectManifest
import com.awakekt.awake.project.AwakeProjectValidator
import com.awakekt.awake.project.ContentFormatTooNewException
import com.awakekt.awake.render.texture.CompressedTextureFormat
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.document.SceneDocument
import com.awakekt.awake.scene.document.SceneNode
import com.awakekt.awake.scene.gltf.GltfAssetResolver
import com.awakekt.awake.scene.rendering.mesh.SceneMeshRenderer
import com.awakekt.awake.scene.runtime.SpawnedNode
import kotlin.coroutines.cancellation.CancellationException

/**
 * One of a project's scenes as it loaded to play: the document at [path], the glTF models its
 * `mesh_renderer`s draw, what its features read, and its physics world when it has bodies or
 * characters, which [close] destroys.
 */
internal class ProjectScene(
    val path: String,
    document: SceneDocument,
    models: GltfAssetResolver,
    physics: PhysicsWorld?,
    content: SceneContent,
    preloadedModels: List<String> = emptyList(),
) : AutoCloseable {
    var document: SceneDocument = document
        private set
    var documentReleased: Boolean = false
        private set
    var models: GltfAssetResolver = models
        private set
    var physics: PhysicsWorld? = physics
        private set
    var content: SceneContent = content
        private set
    private var heldPreloadPaths: List<String> = preloadedModels

    /** The models spawned nodes draw that the scene didn't load, loaded as they are spawned. */
    var spawnedModels = SpawnedModels(models)
        private set

    // The nodes spawned into the scene, despawned when a switch leaves it. Read and written on the frame thread.
    private val spawned = mutableListOf<SpawnedNode>()
    private var pruneAt = SPAWNED_PRUNE_MIN
    private var closed = false

    /** Keeps [node] to despawn when a switch leaves this scene, forgetting the nodes already gone from [world]. */
    fun track(node: SpawnedNode, world: World) {
        if (spawned.size >= pruneAt) {
            spawned.removeAll { !world.isAlive(it.root) }
            pruneAt = maxOf(SPAWNED_PRUNE_MIN, spawned.size * 2)
        }
        spawned += node
    }

    /** Despawns every node spawned into this scene, giving back what their renderers held. */
    fun despawnAll() {
        spawned.forEach(SpawnedNode::despawn)
        spawned.clear()
    }

    /**
     * Releases the decoded [SceneDocument.nodes] and [SceneDocument.extensions] trees once this
     * scene has been planned and instantiated into a [World], retaining only the lightweight header
     * (`version` and `name`) so callers reading `LoadedProject.scene.name` still observe the active
     * scene while terrain sample arrays and node ASTs become eligible for garbage collection.
     * Calling twice is harmless.
     */
    fun releaseDocumentAfterInstantiation() {
        if (documentReleased) return
        documentReleased = true
        if (document.nodes.isEmpty() && document.extensions.isEmpty()) return
        document = SceneDocument(version = document.version, name = document.name)
    }

    /**
     * Releases the temporary model holds acquired during scene preloading once the scene's entities
     * have been instantiated and uploaded, allowing [GltfAssetResolver] LRU eviction and memory
     * trims to reclaim unreferenced models on low-RAM devices. Idempotent.
     */
    fun releasePreloadHolds() {
        val held = heldPreloadPaths
        if (held.isEmpty()) return
        heldPreloadPaths = emptyList()
        held.forEach(models::releaseModel)
    }

    /**
     * Destroys the physics world, if the scene had one, stops loading models, and releases retained
     * scene document, model resolver, and feature content references. Closing twice is harmless.
     */
    override fun close() {
        if (closed) return
        closed = true
        documentReleased = true
        releasePreloadHolds()
        physics?.destroy()
        physics = null
        spawnedModels.close()
        spawned.clear()
        val emptyModels = GltfAssetResolver()
        document = SceneDocument()
        models = emptyModels
        content = SceneContent.Empty
        spawnedModels = SpawnedModels(emptyModels).also { it.close() }
    }
}

@Suppress("LongParameterList")
internal suspend fun loadProjectInto(
    registry: SceneComponentRegistry?,
    files: AssetSource,
    capabilities: List<SceneFeature>,
    hasRenderer: Boolean,
    physicsWorld: (suspend () -> PhysicsWorld)?,
    entryScene: String? = null,
    onProgress: (Float) -> Unit = {},
    sharedStrings: Strings? = null,
    gate: EntryGate? = null,
): LoadedProject {
    val progress = ProgressReporter(onProgress)
    progress.report(0f)
    val manifest = AwakeProjectValidator.decodeManifest(files.readText(PROJECT_MANIFEST))
    if (manifest.formatVersion > MANIFEST_FORMAT_VERSION) {
        throw ContentFormatTooNewException("project manifest", manifest.formatVersion, MANIFEST_FORMAT_VERSION)
    }
    val issues = AwakeProjectValidator.manifestIssues(manifest)
    require(issues.isEmpty()) { "$PROJECT_MANIFEST is invalid: ${issues.joinToString("; ")}" }
    val scenePath = entryScene?.also {
        require(AwakeProjectValidator.isSafeProjectPath(it)) { "'$it' is not a project-relative path" }
    } ?: manifest.entryScene
    val installed = installedFeatures(capabilities)
    requireRequiredPlugins(manifest, installed)

    if (registry == null) installProjectComponents(capabilities) else registry.registerProjectComponents(capabilities)
    val ownStrings = if (sharedStrings == null) loadProjectStrings(files) else null
    val waitsFor = gate?.let { if (files.gates(scenePath)) scenePath else null }
    val entry = if (waitsFor == null) {
        files.prefetchSceneContent(scenePath, progress::report)
        loadProjectScene(scenePath, manifest, files, registry, installed, hasRenderer, physicsWorld)
    } else {
        loadPlaceholder(checkNotNull(gate), manifest, files, registry, installed, hasRenderer, physicsWorld, progress::report)
    }
    // The app's instance gets the project's tables only once nothing else can fail the load.
    val added = sharedStrings?.let { shared ->
        val tables = StringTableSource.assets(files)
        try {
            addProjectStrings(shared, tables)
        } catch (cancelled: CancellationException) {
            // A switch cancelled part way may have left the source in; take it out again.
            removeProjectStrings(shared, tables)
            entry.close()
            throw cancelled
        }
        tables
    }
    val strings = sharedStrings ?: ownStrings
    progress.report(1f)
    return LoadedProject(manifest, entry, capabilities, registry, files, hasRenderer, physicsWorld, strings, added).also {
        it.pendingEntryScene = waitsFor
    }
}

/**
 * Adds the project's `strings/` [tables] to [strings], an instance the app made before the project
 * loaded, at [StringLayer.Game], keeping its locale: the tables for that locale are read now, and
 * another's when a switch asks for it. Added after the app's own game tables, so the project's text
 * wins where both have a key in the same locale. A table the project lacks is no table.
 */
internal suspend fun addProjectStrings(strings: Strings, tables: StringTableSource) {
    strings.addSource(tables, StringLayer.Game)
}

/**
 * Takes [tables], which [addProjectStrings] added, out of [strings] again, from a caller that can't
 * suspend, such as [LoadedProject.close], through [Strings.removeSourceSoon], which starts no coroutine.
 *
 * When nothing else is changing [strings] it finishes before this returns, and text read after it has
 * no project text. A locale switch or source change in flight finishes first, and the removal runs
 * right after it, on the thread that finished it. Lookups in flight keep the tables they started
 * with, as for any change to [strings]. Only [tables] is removed, never the app's own.
 */
internal fun removeProjectStrings(strings: Strings, tables: StringTableSource) {
    strings.removeSourceSoon(tables)
}

/**
 * The project's `strings/` tables, in the device's locale, read through [files] as the rest of its
 * content is; null when it has no table for the default locale. Only the active locale's table and
 * the default's are read now, and another's when a switch asks for it.
 */
internal suspend fun loadProjectStrings(files: AssetSource): Strings? {
    val defaultTable = AssetPath("${StringTableSource.DEFAULT_DIRECTORY}/${LocaleId.English.tag}.json")
    if (!files.exists(defaultTable)) return null
    return Strings.load(StringTableSource.assets(files), locale = systemLocale(), defaultLocale = LocaleId.English)
}

/**
 * Reads the project's scene at [path], as [loadProject] reads its entry scene, for a switch to play
 * it: decoded and checked with the project's registry, its models and its features' content
 * loaded, and its physics world made. Throws [IllegalArgumentException] for a path that leaves the
 * project and for everything [loadProject] refuses in a scene. [onProgress] gets the share of the
 * scene's content bytes that have arrived, as [SceneSwitchState.Loading.progress] defines it.
 */
internal suspend fun LoadedProject.loadScene(path: String, onProgress: (Float) -> Unit = {}): ProjectScene {
    require(AwakeProjectValidator.isSafeProjectPath(path)) { "'$path' is not a project-relative path" }
    files.prefetchSceneContent(path, onProgress)
    return loadProjectScene(
        path,
        manifest,
        files,
        componentRegistry,
        installedFeatures(capabilities),
        hasRenderer,
        physicsWorld,
        compressedFormats = { compressedTextureFormats },
    )
}

/** The scene at [path], read with what its project was loaded with, as [loadProject] reads the entry scene. */
@Suppress("LongParameterList") // Each is one thing the project was loaded with, which every scene of it loads with too.
internal suspend fun loadProjectScene(
    path: String,
    manifest: AwakeProjectManifest,
    files: AssetSource,
    registry: SceneComponentRegistry?,
    installed: List<SceneFeature>,
    hasRenderer: Boolean,
    physicsWorld: (suspend () -> PhysicsWorld)?,
    compressedFormats: () -> Set<CompressedTextureFormat> = { emptySet() },
): ProjectScene {
    val scene = decodeScene(path, files, registry)
    return projectSceneOf(path, scene, manifest, files, installed, hasRenderer, physicsWorld, compressedFormats)
}

/** [scene], a document read from [path] or made in code, loaded to play as [loadProjectScene] loads a file. */
@Suppress("LongParameterList") // As loadProjectScene's.
internal suspend fun projectSceneOf(
    path: String,
    scene: SceneDocument,
    manifest: AwakeProjectManifest,
    files: AssetSource,
    installed: List<SceneFeature>,
    hasRenderer: Boolean,
    physicsWorld: (suspend () -> PhysicsWorld)?,
    compressedFormats: () -> Set<CompressedTextureFormat> = { emptySet() },
): ProjectScene {
    warnUnlistedTags(manifest, scene, path)
    warnUnlistedSortingLayers(manifest, scene, path)
    val models = GltfAssetResolver().apply { readProjectFiles(files, compressedFormats) }
    val preloadedModels = if (hasRenderer) {
        scene.nodes.flatMap { it.meshNames() }
            .filter(models::canResolveMesh)
            .map(models::modelPath)
            .distinct()
    } else {
        emptyList()
    }
    preloadedModels.forEach {
        // Hold every model referenced by this scene until instantiation finishes so a scene with
        // more skinned models than LOW_RAM_MAX_RETAINED_SCENES cannot evict earlier models mid-load.
        models.acquireModel(it)
        models.preload(it)
        // A played scene makes its meshes and materials through the async load path, so the
        // CPU copies can go once they are uploaded; one made again reads its model again (#1753).
        models.releaseAfterUpload(it)
        // Yield between heavy model preloads on single-threaded hosts (e.g. WasmJs) so the
        // browser can paint loading frames instead of stalling across an entire model list.
        yieldIfSingleThreadedHost()
    }
    // Every file is read before the physics world exists, so a missing model, or a load cancelled
    // part way, leaves no world behind that nothing would destroy.
    val content = loadContent(scene, files, installed, path, SceneContent.Builder(emptyMap(), hasRenderer))
    val physics = if (PhysicsFeature.needsPhysics(scene)) {
        requireNotNull(physicsWorld) { "$path has physics bodies or characters; pass a physicsWorld factory" }()
    } else {
        null
    }
    return ProjectScene(path, scene, models, physics, content, preloadedModels)
}

private fun SceneNode.meshNames(): List<String> =
    components.filterIsInstance<SceneMeshRenderer>().map { it.mesh } + children.flatMap { it.meshNames() }

/** The newest project manifest format this build reads. */
private const val MANIFEST_FORMAT_VERSION = 1

/** How many spawned nodes a scene keeps before it first forgets the ones already despawned. */
private const val SPAWNED_PRUNE_MIN = 32
