/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.core.host.DeviceProfile
import com.awakekt.awake.core.host.readDeviceProfile
import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.FrameThreadGuard
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.texture.GpuImageSource
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.render.texture.asGpuImageSource
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.mesh.LodFollow
import com.awakekt.awake.scene.rendering.mesh.LodGroup
import com.awakekt.awake.scene.rendering.mesh.LodLevel
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneMeshRenderer
import com.awakekt.awake.scene.rendering.mesh.SceneRenderableRequest
import kotlinx.coroutines.CoroutineScope
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

typealias SceneMeshFactory = SceneAppLifecycleRuntime.() -> Mesh

/** Supplies decoded pixels for a named sprite image. */
typealias SceneTextureFactory = () -> TextureAsset

typealias SceneMaterialFactory = SceneAppLifecycleRuntime.() -> Material
typealias SceneMeshRendererFactory = SceneAppLifecycleRuntime.() -> MeshRenderer

/**
 * Composite key pairing a mesh asset name with a material asset name.
 *
 * @property mesh The identifier of the mesh asset.
 * @property material The identifier of the material asset.
 */
data class SceneRenderableKey(
    val mesh: String,
    val material: String,
)

/**
 * Builds and caches a scene's GPU assets by name, and owns when they die.
 *
 * ### Why there is a reference count
 *
 * Every asset used to live until [dispose] at session teardown, which is correct for a scene
 * loaded once. It is a leak for a streamed one: `WorldPartitionSystem` can now load and unload
 * cells continuously, and an unloading cell that removes its entities has no way to free the
 * meshes those entities referenced.
 *
 * [requireMesh]/[requireMaterial] therefore acquire, and [releaseMesh]/[releaseMaterial] let go.
 * An asset is destroyed when its last holder releases it, so two cells sharing a mesh do not
 * destroy it out from under each other -- the case that makes a plain "destroy on unload" wrong.
 *
 * A caller that never releases keeps the old behaviour exactly: the count stays above zero and
 * [dispose] cleans up. No existing caller changed.
 *
 * ### The budget bounds retained meshes, not live ones
 *
 * A budget cannot evict what something is drawing, so it can only govern assets nothing holds.
 * With plain refcounting there are none -- the last release destroys immediately -- so
 * [retainedMeshBudgetBytes] changes that: a released mesh is *kept* for reuse instead, and
 * re-acquiring it costs nothing. That is what a player crossing a cell boundary back and forth
 * needs, and it is also the only way an eviction policy has anything to act on.
 *
 * Over budget, the least-recently-released mesh is destroyed first. A budget of zero -- the
 * default -- retains nothing and behaves exactly as destroy-on-last-release did, so this is opt-in.
 *
 * Materials are refcounted but not budgeted: a material is a small uniform buffer plus textures
 * the `Renderer` owns, so counting one would either miss most of its cost or double-count a
 * shared texture. Meshes are where a streamed world's memory actually goes.
 *
 * Still no eviction of *live* assets, which would mean destroying something mid-draw.
 */
@OptIn(ExperimentalAtomicApi::class)
class SceneAssetLibrary(
    private val meshFactories: Map<String, SceneMeshFactory>,
    private val materialFactories: Map<String, SceneMaterialFactory>,
    private val rendererFactories: Map<SceneRenderableKey, SceneMeshRendererFactory>,
    private val dynamicResolvers: List<SceneAssetResolver> = emptyList(),
    /** Bytes of released-but-kept mesh to hold before evicting. Zero destroys on last release. */
    private val retainedMeshBudgetBytes: Long = 0,
    private val textureFactories: Map<String, SceneTextureFactory> = emptyMap(),
) {
    private val meshes = linkedMapOf<String, Mesh>()
    private val materials = linkedMapOf<String, Material>()
    private val meshHolders = mutableMapOf<String, Int>()
    private val materialHolders = mutableMapOf<String, Int>()

    /**
     * Shared GPU materials keyed by resolver content key and active mip-skip, reference-counted by
     * distinct live material names in [materials] so identical texture sets upload once and stay
     * alive until the last referencing material name is released.
     */
    private val sharedMaterials = linkedMapOf<SharedMaterialKey, Material>()
    private val sharedMaterialHolders = mutableMapOf<SharedMaterialKey, Int>()
    private val materialSharedKeys = mutableMapOf<String, SharedMaterialKey>()

    /** Released meshes kept for reuse, eldest first -- `LinkedHashMap` iteration order IS the
     * eviction order, so re-inserting on release is what makes this least-recently-released. */
    private val retainedMeshes = linkedMapOf<String, Mesh>()

    /**
     * Released GPU materials kept for reuse when [retainedMeshBudgetBytes] is positive, keyed by
     * [NamedMaterialKey] or [SharedMaterialKey] in least-recently-released order. Bounded by
     * [maxRetainedMaterials], cleared on [trimMemory] and [dispose].
     */
    private val retainedMaterials = linkedMapOf<Any, Material>()
    internal var maxRetainedMaterials: Int = defaultRetainedMaterialLimit(retainedMeshBudgetBytes)
    private var lastTextureMipSkip: Int = 0

    // How many times [resolve] took holds for each request, so [releaseRenderable] gives back exactly those.
    private val resolvedRequests = mutableMapOf<SceneRenderableRequest, Int>()

    // The first part of each model, under each parent, to get levels: its other parts follow it.
    private val levelLeaders = mutableMapOf<Pair<Entity, String>, Entity>()
    private var retainedBytes = 0L

    // The textures reported as not drawn yet until they load, and as failed, so each is logged once.
    private val awaitedTextures = mutableSetOf<String>()

    /**
     * Counts the textures that settled: one waited for that loaded, or one forgotten so it loads
     * again. A canvas View that keeps its picture draws again when this moves (#1621).
     */
    internal var textureSettles = 0
        private set

    /**
     * [textureSettles], after asking again for each texture still waited for: a View that keeps its
     * picture asks for its textures only when it draws, so nothing else would see them load.
     */
    internal fun pollTextureSettles(): Int {
        if (awaitedTextures.isEmpty()) return textureSettles
        val iterator = awaitedTextures.iterator()
        while (iterator.hasNext()) {
            val name = iterator.next()
            if (dynamicResolvers.firstNotNullOfOrNull { it.texture(name) } is SceneTextureLoad.Loaded) {
                iterator.remove()
                textureSettles += 1
            }
        }
        return textureSettles
    }
    private val failedTextures = mutableSetOf<String>()

    // What the frame uploaded from [texture], told to let go of a texture when it is forgotten.
    private val textureUploads = mutableListOf<SceneTextureUploads>()

    // Forgets asked for from any thread, applied on the frame thread by [applyRequestedForgets].
    private val requestedForgets = AtomicReference(NoForgets)

    // The open prewarms; see [prewarm].
    internal val prewarms = ScenePrewarmQueue(this)

    // Bound by the scene session on its frame thread; checks builds there in debug builds.
    internal val frameThread = FrameThreadGuard()

    /**
     * Supplies decoded image data registered under [name]; the sprite render batch caches and owns its
     * GPU material. Throws when none is registered. Drawing asks [texture] instead, which also asks the
     * resolvers and never throws.
     */
    fun requireTexture(name: String): TextureAsset = textureFactories[name]?.invoke()
        ?: error("No scene texture named '$name' is registered.")

    /**
     * The decoded pixels of the texture a `sprite` or `tilemap` names [name], or null when they are not
     * available yet: what the scene runtime draws sprites and tilemaps from, on each frame until it has
     * them.
     *
     * A texture registered by name comes first. Otherwise the first resolver whose
     * [SceneAssetResolver.texture] supplies [name] answers, so a host whose textures are files loaded
     * after the scene is built, such as an editor or a project played from its files, draws them once
     * they load. While one loads, it is logged once as not drawn yet; one that failed to load, or that
     * nothing registers or resolves, is logged once as an error. Neither throws, and what uses it draws
     * nothing.
     */
    fun texture(name: String): TextureAsset? {
        textureFactories[name]?.let { return it() }
        return loadedTexture(name)?.image
    }

    /**
     * [texture] as a [GpuImageSource]: what the scene runtime's sprites and tilemaps upload, so a texture
     * a resolver loaded as a decoded image (in a browser, [AssetSourceTextureResolver]'s) goes to the GPU
     * without a readback (awakekt/awake#1184). Waiting, failing and logging are [texture]'s.
     */
    fun textureImage(name: String): GpuImageSource? {
        textureFactories[name]?.let { return it().asGpuImageSource() }
        return loadedTexture(name)?.source
    }

    private fun loadedTexture(name: String): SceneTextureLoad.Loaded? = when (val load = dynamicResolvers.firstNotNullOfOrNull { it.texture(name) }) {
        is SceneTextureLoad.Loaded -> load.also { if (awaitedTextures.remove(name)) textureSettles += 1 }
        SceneTextureLoad.Loading -> {
            if (awaitedTextures.add(name)) log.info { "Texture '$name' has not loaded yet. Not drawn yet; it draws once it has." }
            null
        }
        is SceneTextureLoad.Failed -> {
            if (failedTextures.add(name)) log.error(load.cause) { "Texture '$name' could not load: ${load.cause.message}. Not drawn." }
            null
        }
        null -> {
            if (failedTextures.add(name)) {
                log.error { "No scene texture named '$name' is registered or could be resolved by installed resolvers. Not drawn." }
            }
            null
        }
    }

    /**
     * Forgets the texture [name], so it is loaded again: what a host calls when its file changed on
     * disk, or failed and has since been fixed. The scene's sprites and tilemaps destroy what they
     * uploaded from it, every resolver drops what it kept of it (see [SceneAssetResolver.forgetTexture]),
     * and the next frame that draws it asks [texture] again: a registered factory is called again, and
     * [AssetSourceTextureResolver] reads the file again. Until the new pixels arrive, what uses it is not
     * drawn, and a texture that is still missing or failing is logged again, once.
     *
     * Call it on the frame thread, between frames, as a system does; from another thread, such as a
     * file watcher's, call [requestForgetTexture] instead. Forgetting a texture nothing has drawn does
     * nothing.
     *
     * @param name The texture's name, as the `sprite` or `tilemap` gives it.
     */
    fun forgetTexture(name: String) {
        textureSettles += 1
        awaitedTextures.remove(name)
        failedTextures.remove(name)
        dynamicResolvers.forEach { it.forgetTexture(name) }
        textureUploads.forEach { it.forgetTexture(name) }
    }

    /**
     * [forgetTexture] for every texture: what a host calls when its resolvers now read other files,
     * such as another project's, or when a game reloads its content. Frame thread only, as
     * [forgetTexture] is; from another thread, call [requestForgetTextures] instead.
     */
    fun forgetTextures() {
        textureSettles += 1
        awaitedTextures.clear()
        failedTextures.clear()
        dynamicResolvers.forEach { it.forgetTextures() }
        textureUploads.forEach { it.forgetTextures() }
    }

    /**
     * Asks for [forgetTexture] of [name] at the start of the next frame: what a host whose file watcher
     * runs on its own thread calls when the file changes. Safe from any thread. The scene runtime applies
     * it before the frame's systems and draws run; a host that runs this library's frames itself calls
     * [applyRequestedForgets]. Asking again before then changes nothing.
     *
     * @param name The texture's name, as the `sprite` or `tilemap` gives it.
     */
    fun requestForgetTexture(name: String) {
        while (true) {
            val asked = requestedForgets.load()
            if (asked.all || name in asked.names) return
            if (requestedForgets.compareAndSet(asked, ForgetRequests(asked.names + name, all = false))) return
        }
    }

    /** Asks for [forgetTextures] at the start of the next frame, as [requestForgetTexture] does. Safe from any thread. */
    fun requestForgetTextures() {
        while (true) {
            val asked = requestedForgets.load()
            if (asked.all) return
            if (requestedForgets.compareAndSet(asked, ForgetRequests(emptySet(), all = true))) return
        }
    }

    /**
     * Forgets what [requestForgetTexture] and [requestForgetTextures] asked for since it last ran. The
     * scene runtime calls it at the start of each frame; a host that drives this library itself calls it
     * on its frame thread, between frames.
     */
    fun applyRequestedForgets() {
        if (requestedForgets.load() === NoForgets) return
        val asked = requestedForgets.exchange(NoForgets)
        if (asked.all) forgetTextures() else asked.names.forEach(::forgetTexture)
    }

    /** Whether [name] is registered by name, so it is ready without a resolver loading it. */
    internal fun isTextureRegistered(name: String): Boolean = name in textureFactories

    /**
     * Where a resolver's texture [name] stands for a prewarm: [texture]'s answer, without its logging.
     * Asking starts the resolver's load, as drawing does.
     */
    internal fun prewarmTexture(name: String): SceneTextureLoad? {
        for (i in 0 until dynamicResolvers.size) {
            dynamicResolvers[i].texture(name)?.let { return it }
        }
        return null
    }

    /**
     * The load mesh [name] needs before it can be built, started or joined in [scope]; null when it can
     * be built now: one registered or already built, or one its resolver has loaded.
     */
    internal fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? {
        var pending: SceneMeshLoad? = if (name !in meshFactories && !isMeshBuilt(name)) findMeshLoad(name, scope) else null
        val levels = if (pending == null) levelsOf(name)?.meshes else null
        if (levels != null) {
            for (i in 0 until levels.size) {
                val level = levels[i]
                if (level !in meshFactories && !isMeshBuilt(level)) {
                    pending = findMeshLoad(level, scope)
                    if (pending != null) break
                }
            }
        }
        return pending
    }

    private fun findMeshLoad(name: String, scope: CoroutineScope): SceneMeshLoad? {
        var load: SceneMeshLoad? = null
        for (i in 0 until dynamicResolvers.size) {
            val resolver = dynamicResolvers[i]
            if (resolver.canResolveMesh(name)) {
                load = resolver.loadMesh(name, scope)
                break
            }
        }
        return load
    }

    /**
     * The load material [name] needs before it can be made without blocking the frame, started in
     * [scope]; null when it can be made now: one registered, already live, retained for reuse, one
     * whose shared GPU material is already live or retained at [mipSkip], or one its resolver has
     * nothing to load for.
     */
    internal fun loadMaterial(name: String, scope: CoroutineScope, mipSkip: () -> Int = { 0 }): SceneMeshLoad? {
        val resolver = resolverForMaterialLoad(name) ?: return null
        val hasShared = (sharedMaterials.isNotEmpty() || retainedMaterials.isNotEmpty()) &&
            resolver.sharedMaterialKey(name)?.let { key ->
                val activeMipSkip = mipSkip()
                lastTextureMipSkip = activeMipSkip
                val sharedKey = SharedMaterialKey(key, activeMipSkip)
                sharedKey in sharedMaterials || sharedKey in retainedMaterials
            } == true
        return if (hasShared) null else resolver.loadMaterial(name, scope)
    }

    /** Zero-allocation overload for [ScenePrewarmQueue], reading mip-skip lazily from [runtime]. */
    internal fun loadMaterial(name: String, scope: CoroutineScope, runtime: SceneAppLifecycleRuntime): SceneMeshLoad? {
        val resolver = resolverForMaterialLoad(name) ?: return null
        val hasShared = (sharedMaterials.isNotEmpty() || retainedMaterials.isNotEmpty()) &&
            resolver.sharedMaterialKey(name)?.let { key ->
                val activeMipSkip = runtime.renderer.textureMipSkip
                lastTextureMipSkip = activeMipSkip
                val sharedKey = SharedMaterialKey(key, activeMipSkip)
                sharedKey in sharedMaterials || sharedKey in retainedMaterials
            } == true
        return if (hasShared) null else resolver.loadMaterial(name, scope)
    }

    private fun resolverForMaterialLoad(name: String): SceneAssetResolver? {
        val isHeld = name in materialFactories || name in materials
        val isRetained = retainedMaterials.isNotEmpty() && NamedMaterialKey(name) in retainedMaterials
        if (isHeld || isRetained) return null
        var found: SceneAssetResolver? = null
        for (i in 0 until dynamicResolvers.size) {
            val resolver = dynamicResolvers[i]
            if (resolver.canResolveMaterial(name)) {
                found = resolver
                break
            }
        }
        return found
    }

    /** Whether [key] draws through a renderer factory of its own, so it holds nothing to prewarm. */
    internal fun hasCustomRenderer(key: SceneRenderableKey): Boolean = key in rendererFactories

    /** Gives each resolver the session's scope, where it runs what it loads off the frame. */
    internal fun attach(sessionScope: CoroutineScope) = dynamicResolvers.forEach { it.attach(sessionScope) }

    /** Has [uploads] let go of what it made from a texture each time [forgetTexture] or [forgetTextures] forgets it. */
    internal fun addTextureUploads(uploads: SceneTextureUploads) {
        textureUploads += uploads
    }

    /** Builds [name] on first use and takes a reference to it; see [releaseMesh]. */
    fun requireMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh {
        frameThread.check("SceneAssetLibrary.requireMesh")
        // Revived before building: a retained mesh is the whole point of retaining it.
        val mesh = retainedMeshes.remove(name)?.also { revived ->
            retainedBytes -= revived.sizeBytes
            meshes[name] = revived
        } ?: meshes.getOrPut(name) {
            val factory = meshFactories[name]
            if (factory != null) return@getOrPut runtime.factory()
            for (resolver in dynamicResolvers) {
                if (resolver.canResolveMesh(name)) {
                    val resolved = resolver.createMesh(runtime, name)
                    if (resolved != null) return@getOrPut resolved
                }
            }
            error("No scene mesh named '$name' is registered or could be resolved by installed plugins.")
        }
        // Counted once it exists, so a mesh that failed to build holds nothing to release.
        meshHolders[name] = (meshHolders[name] ?: 0) + 1
        return mesh
    }

    /** The name a live [mesh] was built under, or null when this library didn't build it. */
    fun meshName(mesh: Mesh): String? = meshes.entries.firstOrNull { it.value === mesh }?.key

    /** Builds [name] on first use and takes a reference to it; see [releaseMaterial]. */
    fun requireMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
        frameThread.check("SceneAssetLibrary.requireMaterial")
        val revived = if (retainedMaterials.isNotEmpty()) retainedMaterials.remove(NamedMaterialKey(name)) else null
        val material = revived?.also {
            materials[name] = it
        } ?: materials.getOrPut(name) { resolveMaterial(runtime, name) }
        materialHolders[name] = (materialHolders[name] ?: 0) + 1
        return material
    }

    private fun resolveMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material {
        materialFactories[name]?.let { return it(runtime) }
        for (i in 0 until dynamicResolvers.size) {
            resolveMaterialFromResolver(dynamicResolvers[i], runtime, name)?.let { return it }
        }
        error("No scene material named '$name' is registered or could be resolved by installed plugins.")
    }

    private fun resolveMaterialFromResolver(
        resolver: SceneAssetResolver,
        runtime: SceneAppLifecycleRuntime,
        name: String,
    ): Material? {
        if (!resolver.canResolveMaterial(name)) return null
        val contentKey = resolver.sharedMaterialKey(name)
        val existing = contentKey?.let { key ->
            val mipSkip = runtime.renderer.textureMipSkip
            lastTextureMipSkip = mipSkip
            val sharedKey = SharedMaterialKey(key, mipSkip)
            sharedMaterials[sharedKey]?.also {
                sharedMaterialHolders[sharedKey] = (sharedMaterialHolders[sharedKey] ?: 0) + 1
                materialSharedKeys[name] = sharedKey
                resolver.onMaterialReused(name)
            } ?: retainedMaterials.remove(sharedKey)?.also { revived ->
                sharedMaterials[sharedKey] = revived
                sharedMaterialHolders[sharedKey] = 1
                materialSharedKeys[name] = sharedKey
                resolver.onMaterialReused(name)
            }
        }
        return existing ?: resolver.createMaterial(runtime, name)?.also { resolved ->
            // Re-query after creation so a fallback upload (e.g. plain white after a decode error)
            // is never cached under the original content key.
            val createdContentKey = resolver.sharedMaterialKey(name)
            if (createdContentKey != null) {
                val mipSkip = runtime.renderer.textureMipSkip
                lastTextureMipSkip = mipSkip
                val createdKey = SharedMaterialKey(createdContentKey, mipSkip)
                retainedMaterials.remove(createdKey)?.destroy()
                if (createdKey !in sharedMaterials) {
                    sharedMaterials[createdKey] = resolved
                    sharedMaterialHolders[createdKey] = 1
                    materialSharedKeys[name] = createdKey
                }
            }
        }
    }

    /**
     * Drops one reference to [name], destroying the mesh when the last holder lets go.
     *
     * Releasing something never acquired throws rather than passing quietly: it means a caller's
     * acquire and release are unbalanced, and the direction that stays silent is the one that
     * double-frees a live GPU buffer.
     *
     * @return true when this call destroyed the mesh.
     */
    fun releaseMesh(name: String): Boolean = release(name, meshHolders, meshes) { mesh ->
        if (retainedMeshBudgetBytes <= 0) {
            mesh.destroy()
        } else {
            retainedMeshes[name] = mesh
            retainedBytes += mesh.sizeBytes
            evictRetainedMeshes()
        }
    }

    /**
     * Destroys least-recently-released meshes until the retained set is within budget.
     *
     * A single mesh larger than the whole budget is destroyed immediately rather than retained
     * forever -- the loop empties the set, which is correct: nothing is holding it, and keeping
     * something over budget defeats having one.
     */
    private fun evictRetainedMeshes() {
        while (retainedBytes > retainedMeshBudgetBytes && retainedMeshes.isNotEmpty()) {
            val eldest = retainedMeshes.keys.first()
            retainedMeshes.remove(eldest)?.let {
                retainedBytes -= it.sizeBytes
                it.destroy()
            }
        }
    }

    /** Bytes currently held in released-but-kept meshes, for a test or a diagnostic. */
    fun retainedMeshBytes(): Long = retainedBytes

    /**
     * Destroys least-recently-released idle meshes until [retainedMeshBytes] is at most
     * [targetBudgetBytes] (default `0`, releasing all idle retained meshes) without touching live
     * held meshes.
     *
     * @param targetBudgetBytes Maximum retained bytes to keep after trimming; clamped to `>= 0`.
     * @return Total mesh bytes freed by this trim pass.
     */
    fun trimRetainedMeshes(targetBudgetBytes: Long = 0L): Long {
        val cap = targetBudgetBytes.coerceAtLeast(0L)
        val before = retainedBytes
        while (retainedBytes > cap && retainedMeshes.isNotEmpty()) {
            val eldest = retainedMeshes.keys.first()
            retainedMeshes.remove(eldest)?.let {
                retainedBytes -= it.sizeBytes
                it.destroy()
            }
        }
        return (before - retainedBytes).coerceAtLeast(0L)
    }

    /**
     * Releases all idle retained GPU meshes and materials and notifies every installed
     * [SceneAssetResolver] to drop unreferenced CPU caches. Called on the frame thread when host
     * memory pressure fires.
     */
    fun trimMemory() {
        trimRetainedMeshes(0L)
        trimRetainedMaterials(0)
        dynamicResolvers.forEach { it.trimMemory() }
        audioClips?.trimMemory()
        particleImages?.trimMemory()
    }

    /** Whether [name] is released but still kept for reuse. */
    fun isMeshRetained(name: String): Boolean = name in retainedMeshes

    internal fun retainedMaterialCount(): Int = retainedMaterials.size

    internal fun isMaterialRetained(name: String): Boolean {
        if (retainedMaterials.isEmpty()) return false
        var retained = NamedMaterialKey(name) in retainedMaterials
        if (!retained) {
            for (i in 0 until dynamicResolvers.size) {
                val resolver = dynamicResolvers[i]
                val key = if (resolver.canResolveMaterial(name)) resolver.sharedMaterialKey(name) else null
                if (key != null && SharedMaterialKey(key, lastTextureMipSkip) in retainedMaterials) {
                    retained = true
                    break
                }
            }
        }
        return retained
    }

    /**
     * Whether mesh [name] is built now, held by a renderer or retained, so a renderer can take it with
     * nothing read first. A mesh that isn't built is made from its resolver's copy of the model.
     */
    fun isMeshBuilt(name: String): Boolean = name in meshes || name in retainedMeshes

    /**
     * Whether material [name] is built now, held by a renderer or retained for reuse, so a renderer
     * can take it with nothing read first.
     */
    fun isMaterialBuilt(name: String): Boolean = name in materials || isMaterialRetained(name)

    /**
     * Drops one reference to [name], releasing the underlying GPU material when no material name
     * still holds it (see [SceneAssetResolver.sharedMaterialKey]). When [retainedMeshBudgetBytes]
     * is positive, the released material is retained in the bounded LRU cache for reuse across cell
     * seams rather than immediately destroyed.
     *
     * @return true when this call released the last holder of the underlying GPU material.
     */
    fun releaseMaterial(name: String): Boolean {
        val count = checkNotNull(materialHolders[name]) {
            "Released '$name', which nothing is holding. An unbalanced release is how a live GPU " +
                "resource gets destroyed while something still draws it."
        }
        if (count > 1) {
            materialHolders[name] = count - 1
            return false
        }
        materialHolders.remove(name)
        val material = materials.remove(name)
        return material != null && releaseUnderlyingMaterial(name, material)
    }

    private fun releaseUnderlyingMaterial(name: String, material: Material): Boolean {
        val sharedKey = materialSharedKeys.remove(name)
        val releasedLastHolder = if (sharedKey == null) {
            true
        } else {
            val sharedCount = sharedMaterialHolders[sharedKey] ?: 0
            if (sharedCount > 1) {
                sharedMaterialHolders[sharedKey] = sharedCount - 1
                false
            } else {
                sharedMaterialHolders.remove(sharedKey)
                sharedMaterials.remove(sharedKey)
                true
            }
        }
        if (!releasedLastHolder) return false
        if (maxRetainedMaterials > 0) {
            retainMaterial(sharedKey ?: NamedMaterialKey(name), material)
        } else {
            material.destroy()
        }
        return true
    }

    private fun retainMaterial(key: Any, material: Material) {
        retainedMaterials.remove(key)?.destroy()
        retainedMaterials[key] = material
        trimRetainedMaterials(maxRetainedMaterials)
    }

    private fun trimRetainedMaterials(targetCount: Int) {
        val cap = targetCount.coerceAtLeast(0)
        while (retainedMaterials.size > cap && retainedMaterials.isNotEmpty()) {
            val eldest = retainedMaterials.keys.first()
            retainedMaterials.remove(eldest)?.destroy()
        }
    }

    /** How many holders [name] has, for a test or a diagnostic. Zero when it is not loaded. */
    fun meshHolderCount(name: String): Int = meshHolders[name] ?: 0

    /** [meshHolderCount] for materials. */
    fun materialHolderCount(name: String): Int = materialHolders[name] ?: 0

    private fun <T> release(
        name: String,
        holders: MutableMap<String, Int>,
        cache: MutableMap<String, T>,
        destroy: (T) -> Unit,
    ): Boolean {
        val count = checkNotNull(holders[name]) {
            "Released '$name', which nothing is holding. An unbalanced release is how a live GPU " +
                "resource gets destroyed while something still draws it."
        }
        if (count > 1) {
            holders[name] = count - 1
            return false
        }
        holders.remove(name)
        cache.remove(name)?.let(destroy)
        return true
    }

    /**
     * Resolves a [SceneRenderableRequest] by constructing or acquiring its [MeshRenderer].
     *
     * @param runtime The active [SceneAppLifecycleRuntime] providing context and factory invocation.
     * @param request The renderable request specifying mesh and material identifiers.
     * @return The instantiated [MeshRenderer] bound with GPU mesh and material resources.
     */
    fun resolve(
        runtime: SceneAppLifecycleRuntime,
        request: SceneRenderableRequest,
    ): MeshRenderer {
        val key = SceneRenderableKey(
            mesh = request.meshRenderer.mesh,
            material = request.meshRenderer.material,
        )
        val customRenderer = rendererFactories[key]
        if (customRenderer != null) {
            return runtime.customRenderer()
        }
        val mesh = requireMesh(runtime, key.mesh)
        var material: Material? = null
        try {
            material = requireMaterial(runtime, key.material)
        } finally {
            // A material that fails to build leaves nothing holding the mesh it was paired with.
            if (material == null) releaseMesh(key.mesh)
        }
        resolvedRequests[request] = (resolvedRequests[request] ?: 0) + 1
        attachLevels(runtime, request, mesh, checkNotNull(material))
        return MeshRenderer(
            mesh = mesh,
            material = checkNotNull(material),
            cullMode = resolveCullMode(request.meshRenderer.cullMode, key),
            transparent = request.meshRenderer.transparent,
            additive = request.meshRenderer.additive,
            billboard = request.meshRenderer.billboard,
            castsShadows = request.meshRenderer.castsShadows,
            maxDrawDistance = request.meshRenderer.maxDrawDistance,
            defaultMaterial = dynamicResolvers.firstNotNullOfOrNull { resolver ->
                resolver.takeIf { it.canResolveMaterial(key.material) }?.materialDefaults(key.mesh, key.material)
            },
        )
    }

    /**
     * Gives back the mesh and material holds [resolve] took for [request], so a scene that unloads
     * frees what it drew. A request [resolve] never built, or built through a custom renderer
     * factory, holds nothing and is ignored.
     */
    fun releaseRenderable(request: SceneRenderableRequest) {
        val count = resolvedRequests[request] ?: return
        if (count > 1) resolvedRequests[request] = count - 1 else resolvedRequests.remove(request)
        releaseMesh(request.meshRenderer.mesh)
        levelsOf(request.meshRenderer.mesh)?.meshes?.forEach(::releaseMesh)
        levelLeaders.values.removeAll { it == request.entity }
        releaseMaterial(request.meshRenderer.material)
    }

    internal fun levelsOf(mesh: String): SceneMeshLevels? =
        dynamicResolvers.firstNotNullOfOrNull { resolver -> resolver.takeIf { it.canResolveMesh(mesh) }?.meshLevels(mesh) }

    /**
     * Gives [request]'s entity an [LodGroup] over its mesh's levels, when a resolver gives it any:
     * it switches the renderer [resolve] returns between [mesh] and each level by screen coverage,
     * drawing them all with [material]. Each level is held as [mesh] is, until [releaseRenderable].
     */
    private fun attachLevels(runtime: SceneAppLifecycleRuntime, request: SceneRenderableRequest, mesh: Mesh, material: Material) {
        val levels = levelsOf(request.meshRenderer.mesh) ?: return
        val meshes = listOf(mesh) + levels.meshes.map { requireMesh(runtime, it) }
        val group = LodGroup(meshes.map { LodLevel(it, material, maxDistance = Float.MAX_VALUE) })
        group.minScreenCoverage = levels.minScreenCoverage
        group.follow = partLeader(runtime, request)?.let(::LodFollow)
        runtime.world.add(request.entity, group)
    }

    /**
     * The part [request]'s entity follows when it draws one part (`<model>#<i>`) of a model whose
     * other parts share its parent: the first such part given levels, so a character's parts switch
     * on the same frame. Null for the first part, and for anything that is not a part.
     */
    private fun partLeader(runtime: SceneAppLifecycleRuntime, request: SceneRenderableRequest): Entity? {
        val key = request.meshRenderer.mesh.takeIf { '#' in it }?.let { name ->
            runtime.world.get<Transform>(request.entity)?.parent?.let { parent -> parent to name.substringBeforeLast('#') }
        } ?: return null
        val leader = levelLeaders[key]?.takeIf { it != request.entity && runtime.world.get<LodGroup>(it) != null }
        if (leader == null) levelLeaders[key] = request.entity
        return leader
    }

    private fun resolveCullMode(cullMode: SceneMeshRenderer.CullMode, key: SceneRenderableKey): CullMode = when (cullMode) {
        SceneMeshRenderer.CullMode.None -> CullMode.None
        SceneMeshRenderer.CullMode.Back -> CullMode.Back
        SceneMeshRenderer.CullMode.Front -> CullMode.Front
        SceneMeshRenderer.CullMode.FromMaterial -> dynamicResolvers.firstNotNullOfOrNull { resolver ->
            resolver.takeIf { it.canResolveMesh(key.mesh) || it.canResolveMaterial(key.material) }
                ?.defaultCullMode(key.mesh, key.material)
        } ?: CullMode.None
    }

    /**
     * Destroys everything still held, whatever its reference count.
     *
     * Session teardown outranks refcounting: a consumer that leaked a reference should not leak
     * the GPU resource too. Anything already released is gone from the caches, so this cannot
     * double-destroy it. Every open [ScenePrewarm] stops, and its [ScenePrewarm.await] throws.
     */
    fun dispose() {
        // Before the caches clear, so no prewarm releases what this destroys.
        prewarms.dispose()
        meshes.values.forEach { mesh -> mesh.destroy() }
        retainedMeshes.values.forEach { mesh -> mesh.destroy() }
        for ((name, material) in materials) {
            if (name !in materialSharedKeys) material.destroy()
        }
        sharedMaterials.values.forEach { material -> material.destroy() }
        retainedMaterials.values.forEach { material -> material.destroy() }
        meshes.clear()
        retainedMeshes.clear()
        retainedBytes = 0
        materials.clear()
        sharedMaterials.clear()
        retainedMaterials.clear()
        sharedMaterialHolders.clear()
        materialSharedKeys.clear()
        meshHolders.clear()
        materialHolders.clear()
        resolvedRequests.clear()
    }

    /** Device-scaled retained-mesh budget recommendations for streamed scenes. */
    companion object {
        private const val FOUR_GIB_BYTES: Long = 4L * 1024L * 1024L * 1024L
        private const val EIGHT_GIB_BYTES: Long = 8L * 1024L * 1024L * 1024L
        private const val BYTES_PER_RETAINED_MATERIAL: Long = 512L * 1024L
        private const val MIN_RETAINED_MATERIALS: Int = 16
        private const val MAX_RETAINED_MATERIALS: Int = 128

        private fun defaultRetainedMaterialLimit(retainedMeshBudgetBytes: Long): Int =
            if (retainedMeshBudgetBytes <= 0L) {
                0
            } else {
                (retainedMeshBudgetBytes / BYTES_PER_RETAINED_MATERIAL)
                    .toInt()
                    .coerceIn(MIN_RETAINED_MATERIALS, MAX_RETAINED_MATERIALS)
            }

        /** Recommended retained idle mesh budget for low-RAM / 4 GB devices (8 MiB). */
        const val LOW_RAM_RETAINED_MESH_BUDGET_BYTES: Long = 8L * 1024L * 1024L

        /** Recommended retained idle mesh budget for mid-tier 4-8 GB devices (24 MiB). */
        const val MID_RAM_RETAINED_MESH_BUDGET_BYTES: Long = 24L * 1024L * 1024L

        /** Recommended retained idle mesh budget for high-RAM / desktop devices (64 MiB). */
        const val HIGH_RAM_RETAINED_MESH_BUDGET_BYTES: Long = 64L * 1024L * 1024L

        /**
         * Returns a [DeviceProfile]-scaled default for [retainedMeshBudgetBytes] so streamed
         * worlds keep bounded idle GPU mesh caches on 4 GB mobile devices.
         */
        fun defaultRetainedMeshBudgetBytes(profile: DeviceProfile = readDeviceProfile()): Long {
            val total = profile.totalMemoryBytes
            return when {
                profile.isLowRamDevice || (total != null && total in 1L..FOUR_GIB_BYTES) -> LOW_RAM_RETAINED_MESH_BUDGET_BYTES
                total != null && total <= EIGHT_GIB_BYTES -> MID_RAM_RETAINED_MESH_BUDGET_BYTES
                else -> HIGH_RAM_RETAINED_MESH_BUDGET_BYTES
            }
        }
    }
}

/** Immutable cache key for a shared GPU material: content digest key plus upload mip-skip. */
private data class SharedMaterialKey(val key: String, val mipSkip: Int)

/** Immutable cache key for a non-shared GPU material retained by exact name. */
private data class NamedMaterialKey(val name: String)

/** Textures asked to be forgotten, by name, or all of them; replaced whole, never changed in place. */
private class ForgetRequests(val names: Set<String>, val all: Boolean)

private val NoForgets = ForgetRequests(emptySet(), all = false)

/** What the frame made on the GPU from the textures [SceneAssetLibrary.texture] gave it, by name. */
internal interface SceneTextureUploads {
    /** Destroys what was made from the texture [name], so the next frame asks for it again. */
    fun forgetTexture(name: String)

    /** [forgetTexture] for every texture. */
    fun forgetTextures()
}

private val log = Logger("scene-assets")
