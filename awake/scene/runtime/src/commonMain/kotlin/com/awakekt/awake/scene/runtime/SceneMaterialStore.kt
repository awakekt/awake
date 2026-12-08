/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.runtime

import com.awakekt.awake.ecs.FrameThreadGuard
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.renderer.TextureSampling
import kotlinx.coroutines.CoroutineScope

/**
 * Owns GPU material caching, per-`mipSkip` isolation, refcounting, and delegation to
 * [SceneSharedMaterialPool] for content-addressed deduplication and bounded LRU retention.
 */
internal class SceneMaterialStore(
    private val materialFactories: Map<String, SceneMaterialFactory>,
    private val dynamicResolvers: List<SceneAssetResolver>,
    private val frameThread: FrameThreadGuard,
    initialMaxRetainedMaterials: Int,
) {
    private val materials = linkedMapOf<MaterialCacheKey, Material>()
    private val materialHolders = mutableMapOf<MaterialCacheKey, Int>()
    val pool = SceneSharedMaterialPool(dynamicResolvers, initialMaxRetainedMaterials)
    var lastTextureMipSkip: Int = 0

    fun loadMaterial(name: String, scope: CoroutineScope, activeMipSkip: Int): SceneMeshLoad? {
        val clamped = TextureSampling.mipSkip(activeMipSkip)
        val cacheKey = MaterialCacheKey(name, clamped)
        val cached = name in materialFactories || cacheKey in materials || pool.isNamedRetained(cacheKey)
        val resolver = if (cached) null else dynamicResolvers.firstOrNull { it.canResolveMaterial(name) }
        val hasShared = resolver != null && pool.hasSharedOrRetained(resolver, name, clamped)
        return if (resolver == null || hasShared) null else resolver.loadMaterial(name, scope)
    }

    fun requireMaterial(runtime: SceneAppLifecycleRuntime, name: String, mipSkip: Int): Material {
        frameThread.check("SceneAssetLibrary.requireMaterial")
        val targetMipSkip = TextureSampling.mipSkip(mipSkip)
        val cacheKey = MaterialCacheKey(name, targetMipSkip)
        val material = pool.reviveNamed(cacheKey)?.also { materials[cacheKey] = it }
            ?: materials.getOrPut(cacheKey) { resolveMaterial(runtime, name, cacheKey) }
        materialHolders[cacheKey] = (materialHolders[cacheKey] ?: 0) + 1
        return material
    }

    fun addMaterialHold(name: String, mipSkip: Int) {
        val cacheKey = MaterialCacheKey(name, TextureSampling.mipSkip(mipSkip))
        val count = checkNotNull(materialHolders[cacheKey]) {
            "Expected live material hold for '$name' at mipSkip=${cacheKey.mipSkip}."
        }
        materialHolders[cacheKey] = count + 1
    }

    fun releaseMaterial(name: String, mipSkip: Int? = null): Boolean {
        val cacheKey = if (mipSkip != null) {
            MaterialCacheKey(name, TextureSampling.mipSkip(mipSkip))
        } else {
            val preferred = MaterialCacheKey(name, lastTextureMipSkip)
            if (preferred in materialHolders) preferred else materialHolders.keys.lastOrNull { it.name == name } ?: preferred
        }
        val count = checkNotNull(materialHolders[cacheKey]) {
            "Released '${cacheKey.name}', which nothing is holding. An unbalanced release is how a live GPU " +
                "resource gets destroyed while something still draws it."
        }
        if (count > 1) {
            materialHolders[cacheKey] = count - 1
            return false
        }
        materialHolders.remove(cacheKey)
        val material = materials.remove(cacheKey)
        return material != null && pool.releaseOrRetain(cacheKey, material)
    }

    fun isBuilt(name: String, mipSkip: Int? = null): Boolean = if (mipSkip != null) {
        val clamped = TextureSampling.mipSkip(mipSkip)
        MaterialCacheKey(name, clamped) in materials || pool.isRetained(name, clamped)
    } else {
        MaterialCacheKey(name, lastTextureMipSkip) in materials ||
            materials.keys.any { it.name == name } ||
            pool.isRetained(name, lastTextureMipSkip)
    }

    fun isBuiltOrShared(name: String, mipSkip: Int): Boolean {
        val clamped = TextureSampling.mipSkip(mipSkip)
        return isBuilt(name, clamped) || pool.hasLiveShared(name, clamped)
    }

    fun holderCount(name: String, mipSkip: Int? = null): Int = if (mipSkip != null) {
        materialHolders[MaterialCacheKey(name, TextureSampling.mipSkip(mipSkip))] ?: 0
    } else {
        var total = 0
        for ((key, count) in materialHolders) {
            if (key.name == name) total += count
        }
        total
    }

    fun dispose() {
        pool.dispose(materials)
        materials.clear()
        materialHolders.clear()
    }

    private fun resolveMaterial(runtime: SceneAppLifecycleRuntime, name: String, cacheKey: MaterialCacheKey): Material {
        materialFactories[name]?.let { factory ->
            return withRendererMipSkip(runtime, cacheKey.mipSkip) { factory(runtime) }
        }
        for (i in 0 until dynamicResolvers.size) {
            val resolver = dynamicResolvers[i]
            if (!resolver.canResolveMaterial(name)) continue
            val material = pool.acquireShared(resolver, name, cacheKey) ?: withRendererMipSkip(runtime, cacheKey.mipSkip) {
                resolver.createMaterial(runtime, name)
            }?.also { created -> pool.registerCreated(resolver, name, cacheKey, created) }
            if (material != null) return material
        }
        error("No scene material named '$name' is registered or could be resolved by installed plugins.")
    }
}

/**
 * Tracks content-addressed shared GPU materials and the bounded LRU retained-material cache,
 * separated from [SceneMaterialStore] to keep each lifecycle responsibility focused.
 */
internal class SceneSharedMaterialPool(
    private val dynamicResolvers: List<SceneAssetResolver>,
    var maxRetainedMaterials: Int,
) {
    private val sharedMaterials = linkedMapOf<SharedMaterialKey, Material>()
    private val sharedMaterialHolders = mutableMapOf<SharedMaterialKey, Int>()
    private val materialSharedKeys = mutableMapOf<MaterialCacheKey, SharedMaterialKey>()
    private val retainedMaterials = linkedMapOf<Any, Material>()

    val retainedCount: Int get() = retainedMaterials.size

    fun isNamedRetained(cacheKey: MaterialCacheKey): Boolean =
        retainedMaterials.isNotEmpty() && cacheKey in retainedMaterials

    fun reviveNamed(cacheKey: MaterialCacheKey): Material? =
        if (retainedMaterials.isNotEmpty()) retainedMaterials.remove(cacheKey) else null

    fun hasSharedOrRetained(resolver: SceneAssetResolver, name: String, mipSkip: Int): Boolean {
        val key = if (sharedMaterials.isEmpty() && retainedMaterials.isEmpty()) null else resolver.sharedMaterialKey(name)
        return key != null && SharedMaterialKey(key, mipSkip).let { it in sharedMaterials || it in retainedMaterials }
    }

    fun hasLiveShared(name: String, mipSkip: Int): Boolean =
        sharedMaterials.isNotEmpty() && hasSharedKeyIn(sharedMaterials, dynamicResolvers, name, mipSkip)

    fun isRetained(name: String, mipSkip: Int): Boolean {
        val clamped = TextureSampling.mipSkip(mipSkip)
        return retainedMaterials.isNotEmpty() && (
            MaterialCacheKey(name, clamped) in retainedMaterials ||
                hasSharedKeyIn(retainedMaterials, dynamicResolvers, name, clamped)
            )
    }

    fun acquireShared(resolver: SceneAssetResolver, name: String, cacheKey: MaterialCacheKey): Material? {
        val key = resolver.sharedMaterialKey(name) ?: return null
        val sharedKey = SharedMaterialKey(key, cacheKey.mipSkip)
        return sharedMaterials[sharedKey]?.also {
            sharedMaterialHolders[sharedKey] = (sharedMaterialHolders[sharedKey] ?: 0) + 1
            materialSharedKeys[cacheKey] = sharedKey
            resolver.onMaterialReused(name)
        } ?: retainedMaterials.remove(sharedKey)?.also { revived ->
            sharedMaterials[sharedKey] = revived
            sharedMaterialHolders[sharedKey] = 1
            materialSharedKeys[cacheKey] = sharedKey
            resolver.onMaterialReused(name)
        }
    }

    fun registerCreated(resolver: SceneAssetResolver, name: String, cacheKey: MaterialCacheKey, resolved: Material) {
        // Re-query after creation so a fallback upload (e.g. plain white after a decode error)
        // is never cached under the original content key.
        val createdContentKey = resolver.sharedMaterialKey(name) ?: return
        val createdKey = SharedMaterialKey(createdContentKey, cacheKey.mipSkip)
        retainedMaterials.remove(createdKey)?.destroy()
        if (createdKey !in sharedMaterials) {
            sharedMaterials[createdKey] = resolved
            sharedMaterialHolders[createdKey] = 1
            materialSharedKeys[cacheKey] = createdKey
        }
    }

    fun releaseOrRetain(cacheKey: MaterialCacheKey, material: Material): Boolean {
        val sharedKey = materialSharedKeys.remove(cacheKey)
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
            val retainKey: Any = sharedKey ?: cacheKey
            retainedMaterials.remove(retainKey)?.destroy()
            retainedMaterials[retainKey] = material
            trimRetained(maxRetainedMaterials)
        } else {
            material.destroy()
        }
        return true
    }

    fun trimRetained(targetCount: Int) {
        val cap = targetCount.coerceAtLeast(0)
        while (retainedMaterials.size > cap && retainedMaterials.isNotEmpty()) {
            val eldest = retainedMaterials.keys.first()
            retainedMaterials.remove(eldest)?.destroy()
        }
    }

    fun dispose(liveMaterials: Map<MaterialCacheKey, Material>) {
        for ((cacheKey, material) in liveMaterials) {
            if (cacheKey !in materialSharedKeys) material.destroy()
        }
        sharedMaterials.values.forEach { it.destroy() }
        retainedMaterials.values.forEach { it.destroy() }
        sharedMaterials.clear()
        retainedMaterials.clear()
        sharedMaterialHolders.clear()
        materialSharedKeys.clear()
    }
}

private fun hasSharedKeyIn(
    map: Map<*, Material>,
    resolvers: List<SceneAssetResolver>,
    name: String,
    mipSkip: Int,
): Boolean {
    var found = false
    for (i in 0 until resolvers.size) {
        val resolver = resolvers[i]
        val key = if (resolver.canResolveMaterial(name)) resolver.sharedMaterialKey(name) else null
        if (key != null && SharedMaterialKey(key, mipSkip) in map) {
            found = true
            break
        }
    }
    return found
}

private inline fun <T> withRendererMipSkip(runtime: SceneAppLifecycleRuntime, mipSkip: Int, block: () -> T): T {
    val renderer = runtime.session.activeRenderer ?: return block()
    val previous = renderer.textureMipSkip
    if (previous != mipSkip) renderer.textureMipSkip = mipSkip
    return try {
        block()
    } finally {
        if (previous != mipSkip && renderer.textureMipSkip != previous) {
            renderer.textureMipSkip = previous
        }
    }
}

/** Active clamped `textureMipSkip` for [this] runtime, or `0` before `ready()` attaches a renderer. */
internal fun SceneAppLifecycleRuntime.activeTextureMipSkip(): Int =
    session.activeRenderer?.let { TextureSampling.mipSkip(it.textureMipSkip) } ?: 0

/** Immutable cache key for a shared GPU material: content digest key plus upload mip-skip. */
internal data class SharedMaterialKey(val key: String, val mipSkip: Int)

/** Immutable cache key for a GPU material slot: material name plus upload mip-skip. */
internal data class MaterialCacheKey(val name: String, val mipSkip: Int)
