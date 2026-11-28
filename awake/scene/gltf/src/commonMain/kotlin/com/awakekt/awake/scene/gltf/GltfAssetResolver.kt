/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.gltf

import com.awakekt.awake.asset.gltf.GltfMesh
import com.awakekt.awake.asset.gltf.GltfParser
import com.awakekt.awake.asset.gltf.LoadedPrimitive
import com.awakekt.awake.asset.gltf.LoadedScene
import com.awakekt.awake.asset.gltf.LoadedSkinnedScene
import com.awakekt.awake.asset.gltf.bindRigidNode
import com.awakekt.awake.asset.gltf.firstSkinnedAsset
import com.awakekt.awake.asset.gltf.restTransform
import com.awakekt.awake.asset.shaderpack.LitShadowUniformLayout
import com.awakekt.awake.asset.shaderpack.TexturedUniformLayout
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.host.DeviceProfile
import com.awakekt.awake.core.host.readDeviceProfile
import com.awakekt.awake.core.host.readResourceBytes
import com.awakekt.awake.core.image.DecodedImage
import com.awakekt.awake.core.image.decodeImage
import com.awakekt.awake.core.io.AssetPath
import com.awakekt.awake.core.io.AssetSource
import com.awakekt.awake.core.io.suspendRunCatching
import com.awakekt.awake.core.logging.Logger
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.pipeline.createImageMaterial
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.renderer.SkinnedUniformLayout
import com.awakekt.awake.render.renderer.createMaterial
import com.awakekt.awake.render.texture.GpuImageSource
import com.awakekt.awake.render.texture.PbrImageSet
import com.awakekt.awake.render.texture.TextureAsset
import com.awakekt.awake.render.texture.TextureFiltering
import com.awakekt.awake.render.texture.asReleasingGpuImageSource
import com.awakekt.awake.render.texture.needsDecode
import com.awakekt.awake.render.texture.releaseImageData
import com.awakekt.awake.scene.rendering.mesh.PbrMaterial
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import com.awakekt.awake.scene.runtime.SceneAssetResolver
import com.awakekt.awake.scene.runtime.SceneMeshLevels
import com.awakekt.awake.scene.runtime.SceneMeshLoad
import kotlinx.coroutines.CoroutineScope

/**
 * Resolves `.gltf` and `.glb` model paths in scenes to meshes and materials.
 *
 * Resolves ANY `.gltf` or `.glb` path dynamically on demand. Zero hardcoded model or character
 * identifiers. Caches loaded scenes so that entities referencing them can have their skeletons,
 * poses, and animation players bound automatically.
 *
 * A skinned `.gltf` draws as parts, one per primitive: `gltf-primitive:<path>#<i>` is its i-th part
 * and `gltf-material:<path>#<i>` that part's base colour texture. Parts are numbered so a number a
 * saved scene holds keeps its meaning: first each node with both a mesh and a skin, by its mesh's
 * first primitive, in file order; then those meshes' other primitives; then the primitives of every
 * mesh node with no skin. Such a rigid node under a joint of the model's first skin is bound to that
 * joint and follows it; one under no joint is drawn in place as static geometry. A textured skinned
 * part is drawn by a `PositionNormalColorUvSkin` pipeline, so the host's render plan must declare
 * one; skinned parts cast no shadow. The model's own path still names its first skinned node's first
 * primitive, untextured.
 */
@Suppress("TooManyFunctions") // One resolver: preload, query and resolve are one lifecycle.
class GltfAssetResolver(
    private val bundledResourceReader: suspend (String) -> ByteArray = { readResourceBytes(it) },
    private val meshBoundsRegistrar: (String, MeshGeometry) -> Unit = { _, _ -> },
) : SceneAssetResolver {
    private val loadedScenes = mutableMapOf<String, LoadedSkinnedScene>()
    private val loadedStaticMeshes = mutableMapOf<String, MeshGeometry>()
    private val loadedMaterials = mutableMapOf<String, LoadedGltfMaterial>()

    /** The factors of each static material with no base colour image, by the key `gltf-material:` names it with. */
    private val untexturedMaterials = mutableMapOf<String, GltfMaterialParameters>()
    private val skinnedPartTextures = mutableMapOf<String, GpuImageSource>()

    /** Each textured skinned part's PBR maps (metallic-roughness, normal, occlusion, emissive), when present. */
    private val skinnedPartPbr = mutableMapOf<String, PbrImageSet>()

    /** Content-addressed dedup key for each textured glTF material slot; cleared by [forget]. */
    private val materialContentKeys = mutableMapOf<String, String>()
    private val loadedMaterialSlots = mutableMapOf<String, List<GltfMaterialSlot>>()
    private val loadedParts = mutableMapOf<String, List<GltfPart>>()
    private val loadedCullModes = mutableMapOf<String, CullMode>()
    private val lodLevels = GltfLodLevels(loadedStaticMeshes)

    /** The last GPU mesh made for each full mesh with levels, whose vertex buffer its levels draw. */
    private val levelBases = mutableMapOf<String, Mesh>()
    private var assetSource: AssetSource = AssetSource { path ->
        suspendRunCatching { bundledResourceReader(path.value) }
    }
    private var imageDecoder: (suspend (ByteArray) -> GpuImageSource?)? = null
    private val loads = GltfModelLoads(this, ::staging)
    private val releases = GltfReleases()
    private val sceneRetention = GltfSceneRetention(loadedScenes, releases::isKept, ::forget)

    /** Maximum unreferenced skinned scenes retained in CPU memory before LRU eviction. */
    var maxRetainedScenes: Int
        get() = sceneRetention.maxRetainedScenes
        set(value) {
            sceneRetention.maxRetainedScenes = value
        }

    /**
     * Marks model [path] as actively held by a live entity or subsystem so LRU eviction and
     * [trimMemory] keep its parsed skeleton and animations resident until [releaseModel].
     */
    fun acquireModel(path: String) = sceneRetention.acquire(path)

    /** Releases one hold acquired via [acquireModel], allowing LRU eviction when count reaches 0. */
    fun releaseModel(path: String) = sceneRetention.release(path)

    /** Active holder count recorded for model [path] via [acquireModel]/[releaseModel]. */
    fun modelHolderCount(path: String): Int = sceneRetention.holderCount(path)

    /** Evicts unreferenced, unpinned skinned scenes under host memory pressure. */
    override fun trimMemory() = sceneRetention.trimUnused()

    /**
     * Retrieves a previously loaded skinned scene by its path.
     *
     * @param path The glTF or GLB asset path.
     * @return The cached [LoadedSkinnedScene], or null if the path has not been preloaded.
     */
    fun getLoadedScene(path: String): LoadedSkinnedScene? = loadedScenes[path]?.also { sceneRetention.touch(path) }

    /**
     * Supplies project-file access for JSON glTF sidecars.
     *
     * @param source The asset source to read project assets and sidecars from.
     */
    fun setAssetSource(source: AssetSource) {
        assetSource = source
    }

    /**
     * Decodes the model's images with [decode] first, such as the Basis Universal KTX2 a project's
     * images were cooked to (`awake:asset:texture-ktx-loader`'s `CookedTextureLoader.decode`, #1211),
     * read in their place by a [setAssetSource] that supplies them. An image [decode] answers null for
     * is decoded as before.
     *
     * @param decode The image in [ByteArray] as a [GpuImageSource], or null to decode it as an image file.
     */
    fun setImageDecoder(decode: suspend (ByteArray) -> GpuImageSource?) {
        imageDecoder = decode
    }

    // decodeImage, not createBitmap: nothing here reads the pixels, so a browser keeps them for the GPU.
    // Anywhere else the pixels go once a material is made from them, and are decoded again for the next.
    private suspend fun decodeTexture(
        bytes: ByteArray,
        digest: String,
        decodedCache: MutableMap<String, DecodedImage>,
    ): GpuImageSource {
        imageDecoder?.invoke(bytes)?.let { return it }
        val decoded = decodedCache.getOrPut(digest) { decodeImage(bytes) }
        return decoded.asReleasingGpuImageSource(bytes)
    }

    /**
     * Preloads a glTF or GLB asset and its external dependencies using the configured asset source.
     *
     * @param path The glTF or GLB asset path to load.
     */
    suspend fun preload(path: String) {
        if (isFullyLoaded(path)) return
        val bytes = assetSource.read(AssetPath(path)).getOrThrow()
        preload(path, bytes)
    }

    /**
     * Preloads caller-provided model bytes and resolves JSON glTF sidecars through [assetSource].
     * Keeping this suspendable prevents an imported `.gltf` from silently losing its external
     * `.bin` or image files just because the model bytes came from a picker.
     *
     * @param path The asset path key for caching the model.
     * @param bytes Raw model file content bytes.
     */
    suspend fun preload(path: String, bytes: ByteArray) {
        // Read once and handed to every stage below: each read its own, so one load of a `.gltf` read
        // its `.bin` and images two or three times (#1621).
        if (isFullyLoaded(path)) return
        val externalResources = externalResourcesOf(path, bytes)
        val hasGeometry = path in loadedStaticMeshes || loadedScenes[path]?.skinnedNodes?.isNotEmpty() == true
        if (!hasGeometry) {
            preload(path, bytes, externalResources)
        }
        if (path !in loadedMaterialSlots) {
            // A model whose textures fail to load still draws, untextured, with lit-shadow.
            suspendRunCatching { preloadMaterials(path, bytes, externalResources) }
                .onFailure { log.warn { "Drawing '$path' untextured: its materials failed to load (${it.message})" } }
        }
    }

    /** Registers model bytes after external resources have been fetched by the suspendable API. */
    private fun preload(path: String, bytes: ByteArray, externalResources: Map<String, ByteArray>) {
        // Keep the skeletal scene when the file (whether `.gltf` or `.glb`) contains skin data;
        // static geometry is only retained as a fallback when no usable skin is present.
        if (path !in loadedScenes) {
            parseSkinnedScene(bytes, externalResources)?.takeIf { it.skinnedNodes.isNotEmpty() }?.let { scene ->
                loadedScenes[path] = scene
                sceneRetention.recordLoaded(path)
                scene.firstSkinnedAsset()?.mesh?.doubleSided?.toCullMode()?.let { loadedCullModes[path] = it }
            }
        }
        val hasSkin = loadedScenes[path]?.skinnedNodes?.isNotEmpty() == true
        if (hasSkin || path in loadedStaticMeshes) return

        if (bytes.isGlb()) {
            val scene = GltfParser.parseScene(bytes, externalResources)
            loadedStaticMeshes[path] = scene.toStaticGeometry()
            scene.defaultCullMode()?.let { loadedCullModes[path] = it }
        } else {
            val json = bytes.decodeToString()
            loadedStaticMeshes[path] = runCatching {
                val scene = GltfParser.parseScene(json.toEmbeddedGlb(), externalResources)
                if (path !in loadedCullModes) scene.defaultCullMode()?.let { loadedCullModes[path] = it }
                scene.toStaticGeometry()
            }.getOrElse {
                // A valid document may omit a scene graph. Preserve the parser's first-primitive
                // fallback for that narrow shape, while still supporting all scene primitives
                // when the document provides nodes/scenes.
                val mesh = GltfParser.parse(json, externalResources)
                if (path !in loadedCullModes) loadedCullModes[path] = mesh.doubleSided.toCullMode()
                mesh.toStaticGeometry()
            }
        }
    }

    /**
     * Forgets everything parsed from the model file at [path] -- its geometry, skinned scene,
     * materials and part textures -- so the next [preload] reads the file again. An editor calls
     * this when the file changed on disk. Meshes and materials already created from it are not
     * touched; they stay until their holders release them.
     */
    fun forget(path: String) {
        loadedScenes.remove(path)
        loadedParts.remove(path)
        loadedMaterialSlots.remove(path)
        loadedStaticMeshes.keys.removeAll { it == path || it.startsWith("$PRIMITIVE_MESH_PREFIX$path#") }
        lodLevels.forget(path)
        levelBases.keys.removeAll { it == path || it.startsWith("$PRIMITIVE_MESH_PREFIX$path#") }
        loadedMaterials.keys.removeAll { it == path || it.startsWith("$path#") }
        untexturedMaterials.keys.removeAll { it == path || it.startsWith("$path#") }
        loadedCullModes.keys.removeAll { isModelCullKey(it, path) }
        materialDefaults.keys.removeAll { it == path || it.startsWith("$path#") }
        skinnedPartDefaults.keys.removeAll { it.startsWith("$PRIMITIVE_MESH_PREFIX$path#") }
        skinnedPartTextures.keys.removeAll { it.startsWith("$path#") }
        skinnedPartPbr.keys.removeAll { it.startsWith("$path#") }
        materialContentKeys.keys.removeAll { it == path || it.startsWith("$path#") }
        releases.forget(path)
        sceneRetention.onForget(path)
    }

    /**
     * Lets go of model [path]'s CPU copies once they are on the GPU: static, LOD, and skinned mesh
     * geometry once uploaded (keeping skeleton, skins, and animation clips for `getLoadedScene`), and
     * material/part images once their materials are made. A mesh or material made again afterwards
     * reads the model again first, through [loadMesh] or [loadMaterial], as a scene's meshes are made;
     * making one with no such load first fails, saying so. Models loaded with [loadModel] are released
     * this way already.
     */
    fun releaseAfterUpload(path: String) = releases.release(path)

    /**
     * Keeps model [path]'s CPU geometry and images for as long as this resolver holds it, as before
     * [releaseAfterUpload]: for a host that reads them itself, such as for picking, collision, or a
     * re-upload after the GPU device is lost.
     */
    fun keepAfterUpload(path: String) = releases.keep(path)

    /**
     * Whether mesh [name]'s geometry was let go of once uploaded and not read again since: making
     * it now fails, and [loadMesh] reads its model again first.
     */
    fun isMeshLetGo(name: String): Boolean = name in releases.droppedMeshes

    /**
     * Whether material [name]'s images (a `gltf-material:` name) were let go of once uploaded and not read
     * again since: made now, it draws untextured, and [loadMaterial] reads its model again first.
     */
    fun isMaterialLetGo(name: String): Boolean =
        name.takeIf { it.startsWith("gltf-material:") }?.removePrefix("gltf-material:")?.let { it in releases.releasedMaterials } == true

    /** [adopt] for a model the async load path read, which is releasable, putting back what was let go of. */
    internal fun adoptLoaded(path: String, from: GltfAssetResolver) {
        val dropped = releases.droppedMeshesOf(path)
        val releasedMaterials = releases.releasedMaterialsOf(path)
        if (dropped.isNotEmpty() || releasedMaterials.isNotEmpty()) {
            from.loadedScenes[path]?.let {
                loadedScenes[path] = it
                sceneRetention.recordLoaded(path)
                loadedParts.remove(path)
            }
        }
        adopt(path, from)
        for (key in dropped) {
            if (key in loadedStaticMeshes || path in loadedScenes) releases.droppedMeshes -= key
        }
        for (key in releasedMaterials) {
            from.loadedMaterials[key]?.let { loadedMaterials[key] = it }
            from.skinnedPartTextures[key]?.let { skinnedPartTextures[key] = it }
            from.skinnedPartPbr[key]?.let { skinnedPartPbr[key] = it }
            from.materialContentKeys[key]?.let { materialContentKeys[key] = it }
            releases.releasedMaterials -= key
        }
        releases.release(path)
    }

    // Everything a preload makes is here, so preloading it again reads nothing: not the file, not its sidecars.
    private fun isFullyLoaded(path: String): Boolean =
        path in loadedMaterialSlots && (path in loadedStaticMeshes || path in loadedScenes)

    /**
     * Whether the model file at [path] has been preloaded, or adopted with [adopt], so the meshes and
     * materials it names resolve.
     */
    fun isPreloaded(path: String): Boolean = path in loadedStaticMeshes || path in loadedScenes || path in loadedMaterialSlots

    /**
     * Takes what [from] parsed from the model file at [path] -- its geometry, skinned scene, materials
     * and part textures -- as though this resolver had preloaded it. Whatever this resolver already
     * holds for [path] stays.
     *
     * A resolver is not safe to preload into on one thread while another resolves meshes from it. A
     * host that loads a model while its scene plays preloads it into a resolver of its own off the frame
     * thread, where nothing else reads it, and adopts it into the scene's resolver on the frame thread.
     */
    fun adopt(path: String, from: GltfAssetResolver) {
        from.loadedScenes[path]?.let {
            loadedScenes.getOrPut(path) { it }
            sceneRetention.recordLoaded(path)
        }
        from.loadedMaterialSlots[path]?.let { loadedMaterialSlots.getOrPut(path) { it } }
        from.loadedStaticMeshes.forEach { (key, geometry) ->
            val base = if (lodLevels.isLevelKey(key)) lodLevels.baseKey(key) else key
            if (base == path || base.startsWith("$PRIMITIVE_MESH_PREFIX$path#")) loadedStaticMeshes.getOrPut(key) { geometry }
        }
        lodLevels.adopt(path, from.lodLevels)
        loadedMaterials.adoptModel(from.loadedMaterials, path)
        untexturedMaterials.adoptModel(from.untexturedMaterials, path)
        skinnedPartTextures.adoptModel(from.skinnedPartTextures, path)
        skinnedPartPbr.adoptModel(from.skinnedPartPbr, path)
        materialContentKeys.adoptModel(from.materialContentKeys, path)
        from.loadedCullModes.forEach { (key, mode) ->
            if (isModelCullKey(key, path)) loadedCullModes.getOrPut(key) { mode }
        }
    }

    /** Takes [from]'s entries for the model at [path], its own and its parts', keeping any this map already holds. */
    private fun <T> MutableMap<String, T>.adoptModel(from: Map<String, T>, path: String) =
        from.forEach { (key, value) -> if (key == path || key.startsWith("$path#")) getOrPut(key) { value } }

    /**
     * Starts loading the model file at [path] off the frame thread, in [scope], or joins the load of it
     * already under way, however it was started: by a prewarm, a spawn or this. It reads and decodes the
     * file into a resolver of its own, with this one's asset source and image decoder, and the first
     * [SceneMeshLoad.poll] after it finishes [adopt]s it here, so its meshes and materials resolve.
     * Closing every caller's load before then cancels it, as cancelling [scope] does.
     *
     * Call it, and poll and close what it returns, on the frame thread.
     */
    fun loadModel(path: String, scope: CoroutineScope): SceneMeshLoad = loads.join(path, scope)

    /** [loadModel] for the model [name] is drawn from, when this resolves it and hasn't loaded that model. */
    override fun loadMesh(name: String, scope: CoroutineScope): SceneMeshLoad? {
        if (!canResolveMesh(name)) return null
        val path = modelPath(name)
        val needsLevel = releases.droppedMeshes.isNotEmpty() && hasDroppedLevel(meshLevels(name))
        return if (!isPreloaded(path) || name in releases.droppedMeshes || needsLevel) loadModel(path, scope) else null
    }

    private fun hasDroppedLevel(levels: SceneMeshLevels?): Boolean {
        val meshes = levels?.meshes ?: return false
        var dropped = false
        for (i in 0 until meshes.size) {
            if (meshes[i] in releases.droppedMeshes) {
                dropped = true
                break
            }
        }
        return dropped
    }

    // A resolver like this one, for a load to read a model into off the frame thread.
    private fun staging(): GltfAssetResolver = GltfAssetResolver(bundledResourceReader).also { staged ->
        staged.assetSource = assetSource
        staged.imageDecoder = imageDecoder
    }

    /**
     * Synchronous fallback for the existing editor placement seam. New file-backed callers use
     * [preload] so JSON sidecars are resolved first; picker callers that cannot suspend still get
     * the embedded/data-URI behavior rather than an API that returns nullable bytes.
     */
    fun preloadBytes(path: String, bytes: ByteArray) {
        preload(path, bytes, emptyMap())
    }

    /**
     * Decodes glTF image payloads before the synchronous scene asset library asks for a GPU
     * material. The editor calls this from its coroutine-owned placement path because image
     * decoding is suspendable on every supported platform.
     *
     * A single scene material is required for the current one-mesh scene contract. If primitives
     * disagree about material inputs, geometry remains placeable with baked vertex factors and
     * no misleading texture is applied to the wrong primitive.
     */
    suspend fun preloadMaterials(path: String, bytes: ByteArray) {
        if (path in loadedMaterialSlots) return
        preloadMaterials(path, bytes, externalResourcesOf(path, bytes))
    }

    private suspend fun preloadMaterials(path: String, bytes: ByteArray, external: Map<String, ByteArray>) {
        if (path in loadedMaterialSlots) return
        val skinned = loadedScenes[path] ?: parseSkinnedScene(bytes, external)
            ?.takeIf { it.skinnedNodes.isNotEmpty() }
            ?.also {
                loadedScenes[path] = it
                sceneRetention.recordLoaded(path)
            }
        if (skinned != null && skinned.skinnedNodes.isNotEmpty()) {
            preloadSkinnedParts(path, bytes, external)
        } else {
            preloadStaticSlots(path, bytes, external)
        }
    }

    /**
     * The `.bin` and image files a `.gltf` or `.glb` [bytes] names, read next to [path].
     * For `.glb` files (such as low-poly kits referencing external `Textures/colormap.png`),
     * missing external sidecars degrade cleanly to an empty map with a warning so standalone
     * `.glb` geometry still loads untextured.
     */
    private suspend fun externalResourcesOf(path: String, bytes: ByteArray): Map<String, ByteArray> =
        if (bytes.isGlb()) {
            GltfParser.loadExternalResources(bytes, AssetPath(path), assetSource).getOrElse { failure ->
                log.warn { "External sidecars for '$path' could not be loaded (${failure.message}); drawing untextured" }
                emptyMap()
            }
        } else {
            GltfParser.loadExternalResources(bytes.decodeToString(), AssetPath(path), assetSource).getOrThrow()
        }

    private suspend fun preloadStaticSlots(path: String, bytes: ByteArray, external: Map<String, ByteArray>) {
        val scene = parseStaticScene(bytes, external)
        val primitives = scene.meshes.flatMap { it.primitives }
        if (primitives.isEmpty()) return

        val decodedCache = HashMap<String, DecodedImage>()
        val slots = mutableListOf<GltfMaterialSlot>()
        primitives.forEachIndexed { index, primitive ->
            val materialKey = if (primitives.size == 1) path else "$path#$index"
            val material = primitive.toLoadedMaterial { imageBytes, digest -> decodeTexture(imageBytes, digest, decodedCache) }
            registerMaterial(materialKey, material, primitive)
            val meshKey = if (primitives.size == 1) path else "$PRIMITIVE_MESH_PREFIX$path#$index"
            loadedStaticMeshes[meshKey] = listOf(primitive).toStaticGeometry(textured = material != null)
            loadedCullModes[meshKey] = primitive.doubleSided.toCullMode()
            slots += GltfMaterialSlot(
                mesh = meshKey,
                material = material?.let { "gltf-material:$materialKey" } ?: "lit-shadow",
                parameters = material?.parameters,
                doubleSided = primitive.doubleSided,
            )
        }
        scene.defaultCullMode()?.let { loadedCullModes[path] = it }
        loadedMaterialSlots[path] = slots
        preloadLevels(path, bytes, slots, external)
    }

    /**
     * Keeps [material] under [key], or, for a primitive with no base colour image, its factors alone, so
     * `gltf-material:<key>` resolves either way: glTF allows a material with no textures (#1409).
     */
    private fun registerMaterial(key: String, material: LoadedGltfMaterial?, primitive: LoadedPrimitive) {
        if (material != null) {
            loadedMaterials[key] = material
            materialContentKeys[key] = material.contentKey
        } else {
            untexturedMaterials[key] = primitive.toMaterialParameters()
        }
    }

    /** The model's `MSFT_lod` levels, for each mesh its slots name and for the whole model, when it has any. */
    private suspend fun preloadLevels(path: String, bytes: ByteArray, slots: List<GltfMaterialSlot>, external: Map<String, ByteArray>) {
        val keys = slots.associate { it.mesh to (it.material != UNTEXTURED_MATERIAL) }.toMutableMap()
        keys.getOrPut(path) { false }
        lodLevels.preload(path, bytes, external, keys)
    }

    private suspend fun preloadSkinnedParts(path: String, bytes: ByteArray, external: Map<String, ByteArray>) {
        val decodedCache = HashMap<String, DecodedImage>()
        loadedMaterialSlots[path] = parts(path).orEmpty().mapIndexed { index, part ->
            val key = "$path#$index"
            when (part) {
                is GltfPart.Skinned -> {
                    val mesh = part.mesh
                    preloadSkinnedPartTextures(key, mesh, decodedCache)
                    val meshKey = "$PRIMITIVE_MESH_PREFIX$key"
                    loadedCullModes[meshKey] = mesh.doubleSided.toCullMode()
                    GltfMaterialSlot(
                        mesh = meshKey,
                        material = if (mesh.isTextured) "gltf-material:$key" else "skinned-material",
                        parameters = mesh.toMaterialParameters(),
                        doubleSided = mesh.doubleSided,
                    )
                }
                // Drawn and textured as a static model's primitive is, so it takes the same slot.
                is GltfPart.Static -> {
                    val material = part.primitive.toLoadedMaterial { imageBytes, digest -> decodeTexture(imageBytes, digest, decodedCache) }
                    registerMaterial(key, material, part.primitive)
                    val meshKey = "$PRIMITIVE_MESH_PREFIX$key"
                    loadedCullModes[meshKey] = part.primitive.doubleSided.toCullMode()
                    GltfMaterialSlot(
                        mesh = meshKey,
                        material = material?.let { "gltf-material:$key" } ?: "lit-shadow",
                        parameters = material?.parameters,
                        doubleSided = part.primitive.doubleSided,
                    )
                }
            }
        }
        loadedScenes[path]?.firstSkinnedAsset()?.mesh?.doubleSided?.toCullMode()?.let { loadedCullModes[path] = it }
        preloadPartLevels(path, bytes, external)
    }

    private suspend fun preloadSkinnedPartTextures(
        key: String,
        mesh: GltfMesh,
        decodedCache: MutableMap<String, DecodedImage>,
    ) {
        val baseBytes = mesh.baseColorImageBytes?.takeIf { mesh.isTextured } ?: return
        val baseDigest = imageDigest(baseBytes)
        skinnedPartTextures[key] = decodeTexture(baseBytes, baseDigest, decodedCache)
        val mrDigest = mesh.metallicRoughnessImageBytes?.let(::imageDigest)
        val normalDigest = mesh.normalImageBytes?.let(::imageDigest)
        val occDigest = mesh.occlusionImageBytes?.let(::imageDigest)
        val emissiveDigest = mesh.emissiveImageBytes?.let(::imageDigest)
        val pbrImages = PbrImageSet(
            metallicRoughness = mesh.metallicRoughnessImageBytes?.let { decodeTexture(it, checkNotNull(mrDigest), decodedCache) },
            normal = mesh.normalImageBytes?.let { decodeTexture(it, checkNotNull(normalDigest), decodedCache) },
            occlusion = mesh.occlusionImageBytes?.let { decodeTexture(it, checkNotNull(occDigest), decodedCache) },
            emissive = mesh.emissiveImageBytes?.let { decodeTexture(it, checkNotNull(emissiveDigest), decodedCache) },
        )
        pbrImages.takeUnless { it.isEmpty }?.let { skinnedPartPbr[key] = it }
        materialContentKeys[key] = gltfMaterialContentKey(
            uniformFloatCount = SkinnedUniformLayout.total,
            filtering = TextureFiltering.Linear,
            baseColorDigest = baseDigest,
            metallicRoughnessDigest = mrDigest,
            normalDigest = normalDigest,
            occlusionDigest = occDigest,
            emissiveDigest = emissiveDigest,
        )
    }

    /** A skinned model's `MSFT_lod` levels, part by part, when it has any. Its parts keep their vertices. */
    private suspend fun preloadPartLevels(path: String, bytes: ByteArray, external: Map<String, ByteArray>) {
        if (bytes.isGlb()) return
        val keys = loadedMaterialSlots[path].orEmpty().map { it.mesh }
        lodLevels.preloadParts(path, bytes, keys, ::partGeometry, { level ->
            runCatching { GltfParser.parseSkinned(level.decodeToString(), external).parts() }.getOrNull()?.map { part ->
                when (part) {
                    is GltfPart.Skinned -> part.mesh.indices
                    is GltfPart.Static -> part.primitive.indices
                }
            }
        })
    }

    /** The parts of the skinned model at [path], built once from its loaded scene; null when none is loaded. */
    private fun parts(path: String): List<GltfPart>? =
        loadedScenes[path]?.let { scene -> loadedParts.getOrPut(path) { scene.parts() } }

    private fun part(name: String): GltfPart? = name.takeIf { it.startsWith(PRIMITIVE_MESH_PREFIX) }
        ?.let { parts(modelPath(it))?.getOrNull(it.substringAfterLast('#').toIntOrNull() ?: -1) }

    /** The geometry the part [name] draws, or null when it names no part of a skinned model. */
    internal fun partGeometry(name: String): MeshGeometry? = when (val part = part(name)) {
        null -> null
        is GltfPart.Skinned -> part.mesh.let { mesh ->
            if (part.textured) {
                MeshGeometry(mesh.toInterleavedPositionNormalColorUvSkin(), mesh.indices, format = VertexFormat.PositionNormalColorUvSkin)
            } else {
                MeshGeometry(mesh.toInterleavedSkinned(), mesh.indices, format = VertexFormat.PositionNormalColorSkin)
            }
        }
        is GltfPart.Static -> listOf(part.primitive).toStaticGeometry(textured = name.removePrefix(PRIMITIVE_MESH_PREFIX) in loadedMaterials)
    }

    /**
     * Returns the material key to persist in a placed scene descriptor.
     *
     * @param path The glTF or GLB asset path.
     * @return Material identifier string to use in scene definitions.
     */
    fun materialName(path: String): String = if (path in loadedMaterials) {
        "gltf-material:$path"
    } else {
        "lit-shadow"
    }

    /**
     * Retrieves the parsed material parameters associated with the specified model asset path.
     *
     * @param path The glTF or GLB asset path.
     * @return The material parameters, or null if no material was loaded for the path.
     */
    fun materialParameters(path: String): GltfMaterialParameters? = loadedMaterials[path]?.parameters

    /**
     * Per-primitive render inputs for imported models with more than one glTF material.
     *
     * @param path The glTF or GLB asset path.
     * @return List of material slots for the model, or an empty list if none exist.
     */
    fun materialSlots(path: String): List<GltfMaterialSlot> = loadedMaterialSlots[path].orEmpty()

    /**
     * The model file behind [meshName]: a `gltf-primitive:<path>#<index>` mesh is one primitive of `<path>`.
     *
     * @param meshName Name or compound identifier of the mesh.
     * @return Base model file path.
     */
    fun modelPath(meshName: String): String {
        val base = lodLevels.baseKey(meshName)
        return if (base.startsWith(PRIMITIVE_MESH_PREFIX)) {
            base.removePrefix(PRIMITIVE_MESH_PREFIX).substringBeforeLast('#')
        } else {
            base
        }
    }

    override fun canResolveMesh(name: String): Boolean = modelPath(name).let { path ->
        path.endsWith(".gltf", ignoreCase = true) || path.endsWith(".glb", ignoreCase = true)
    }

    override fun createMesh(runtime: SceneAppLifecycleRuntime, name: String): Mesh? {
        if (name in releases.droppedMeshes) {
            error("glTF mesh '$name' let go of its CPU copy once uploaded; load it again with loadMesh before making it.")
        }
        val geometry = partGeometry(name) ?: loadedScenes[name]
            ?.firstSkinnedAsset()
            ?.let { skinnedAsset ->
                MeshGeometry(
                    skinnedAsset.mesh.toInterleavedSkinned(),
                    skinnedAsset.mesh.indices,
                    format = VertexFormat.PositionNormalColorSkin,
                )
            } ?: loadedStaticMeshes[name] ?: error(
            "glTF asset '$name' has not been preloaded. Ensure the scene or plugin preloaded it.",
        )
        meshBoundsRegistrar(name, geometry)
        // A level differs from its full mesh only in its triangles: it draws the full mesh's vertex buffer.
        val level = lodLevels.isLevelKey(name)
        val base = if (level) levelBases[lodLevels.baseKey(name)] else null
        val mesh = if (base != null) {
            runtime.renderer.createMeshSharingVertices(base, geometry)
        } else {
            runtime.renderer.createMesh(geometry).also { mesh -> if (!level && meshLevels(name) != null) levelBases[name] = mesh }
        }
        dropUploadedGeometry(name, geometry)
        return mesh
    }

    // Static, LOD level, and skinned CPU geometry all drop once uploaded; loadMesh re-reads the model if needed again.
    private fun dropUploadedGeometry(name: String, geometry: MeshGeometry) {
        val path = modelPath(name)
        if (!releases.isReleasable(path)) return
        if (loadedStaticMeshes[name] === geometry) {
            loadedStaticMeshes.remove(name)
            releases.droppedMeshes += name
        } else if (path in loadedScenes) {
            releases.droppedMeshes += name
        }
        val baseKey = lodLevels.baseKey(name)
        if (allLevelsDropped(baseKey)) levelBases.remove(baseKey)
        if (path in loadedScenes && allSkinnedMeshesDropped(path)) {
            loadedParts.remove(path)
            loadedScenes[path]?.let { loadedScenes[path] = it.withoutGeometry() }
        }
    }

    private fun allLevelsDropped(baseKey: String): Boolean {
        val levels = meshLevels(baseKey) ?: return false
        return baseKey in releases.droppedMeshes && levels.meshes.all { it in releases.droppedMeshes }
    }

    private fun allSkinnedMeshesDropped(path: String): Boolean {
        val slots = loadedMaterialSlots[path]
        val baseKeys = if (slots.isNullOrEmpty()) listOf(path) else slots.map { it.mesh }
        return baseKeys.all { key ->
            key in releases.droppedMeshes && meshLevels(key)?.meshes?.all { it in releases.droppedMeshes } != false
        }
    }

    override fun meshLevels(name: String): SceneMeshLevels? =
        if (lodLevels.isLevelKey(name)) null else lodLevels.levels(name, modelPath(name))

    /**
     * Loads the model file behind [name] off the frame thread when its images were let go once
     * uploaded or when this resolver has not preloaded the model (e.g. after a scene switch or
     * LRU eviction while the GPU mesh is still retained), or decodes off the frame thread any
     * retained images whose pixels were let go (#1619); null when ready to build on the frame thread.
     */
    override fun loadMaterial(name: String, scope: CoroutineScope): SceneMeshLoad? {
        if (!name.startsWith(GLTF_MATERIAL_PREFIX)) return null
        val key = name.removePrefix(GLTF_MATERIAL_PREFIX)
        val path = materialModelPath(key)
        return when {
            // Let go of once uploaded: the model is read again, which brings its images back.
            key in releases.releasedMaterials -> loadModel(path, scope)
            // Not preloaded in this resolver (e.g. after a scene switch or LRU eviction): read the
            // model so its material resolves even when the library still holds or retains its mesh.
            !isPreloaded(path) -> if (canResolveMesh(path)) loadModel(path, scope) else null
            else -> decodePendingMaterial(key, scope)
        }
    }

    private fun decodePendingMaterial(key: String, scope: CoroutineScope): SceneMeshLoad? {
        val loaded = loadedMaterials[key]
        val skinnedTexture = skinnedPartTextures[key]
        val loadedTexture = loaded?.texture
        val skinnedPbr = skinnedPartPbr[key]
        val loadedPbr = loaded?.pbrImages
        val needsDecode = skinnedTexture?.needsDecode == true ||
            loadedTexture?.needsDecode == true ||
            pbrNeedsDecode(skinnedPbr) ||
            pbrNeedsDecode(loadedPbr)
        if (!needsDecode) return null
        val pending = ArrayList<GpuImageSource>(MAX_MATERIAL_DECODE_IMAGES)
        if (skinnedTexture?.needsDecode == true) pending.add(skinnedTexture)
        if (loadedTexture?.needsDecode == true) pending.add(loadedTexture)
        collectPendingPbrImages(skinnedPbr, pending)
        collectPendingPbrImages(loadedPbr, pending)
        return GltfImageDecodeLoad(pending, scope)
    }

    private fun pbrNeedsDecode(pbr: PbrImageSet?): Boolean = pbr != null && (
        pbr.metallicRoughness?.needsDecode == true ||
            pbr.normal?.needsDecode == true ||
            pbr.occlusion?.needsDecode == true ||
            pbr.emissive?.needsDecode == true
        )

    private fun collectPendingPbrImages(pbr: PbrImageSet?, out: MutableList<GpuImageSource>) {
        if (pbr == null) return
        pbr.metallicRoughness?.takeIf { it.needsDecode }?.let(out::add)
        pbr.normal?.takeIf { it.needsDecode }?.let(out::add)
        pbr.occlusion?.takeIf { it.needsDecode }?.let(out::add)
        pbr.emissive?.takeIf { it.needsDecode }?.let(out::add)
    }

    private fun releasePbrImageData(pbr: PbrImageSet?): Boolean {
        if (pbr == null) return false
        var released = false
        pbr.metallicRoughness?.let { if (it.releaseImageData()) released = true }
        pbr.normal?.let { if (it.releaseImageData()) released = true }
        pbr.occlusion?.let { if (it.releaseImageData()) released = true }
        pbr.emissive?.let { if (it.releaseImageData()) released = true }
        return released
    }

    override fun canResolveMaterial(name: String): Boolean =
        name == "skinned-material" || name.startsWith("gltf-material:")

    override fun createMaterial(runtime: SceneAppLifecycleRuntime, name: String): Material? = createMaterial(runtime.renderer, name)

    override fun sharedMaterialKey(name: String): String? {
        if (!name.startsWith("gltf-material:")) return null
        val key = name.removePrefix("gltf-material:")
        return materialContentKeys[key] ?: if (key in untexturedMaterials) gltfUntexturedMaterialKey(LitShadowUniformLayout.total) else null
    }

    override fun onMaterialReused(name: String) {
        releaseUploadedImages(name)
    }

    /**
     * The material [name] resolves to, made through [renderer]: what [createMaterial] does with a scene
     * runtime's renderer. Its textures go through `createImageMaterial`, so a browser's WebGPU copies them
     * on the GPU (awakekt/awake#1184) and every other renderer uploads their CPU pixels. Outside a
     * browser the resolver lets those pixels go once they are uploaded and keeps the image file's bytes
     * (#1619), so a material made again for the same [name] decodes its images again, on this thread. A
     * model marked [releaseAfterUpload], or read by [loadModel], lets go of the images' file bytes too:
     * [loadMaterial] reads the model again before the material is made again, and one made with no such
     * load first draws untextured.
     *
     * A static material with no base colour image resolves to the plain lit material its untextured
     * geometry draws with; its base colour is in that geometry's vertex colours, and [materialDefaults]
     * gives its other factors.
     *
     * An image that fails as its material is made, such as a Basis Universal one whose transcode fails
     * there (#1261), fails that material alone: it draws plain white under the model's own factors, as a
     * model whose images fail to load draws untextured, and the model's other materials keep theirs.
     */
    fun createMaterial(renderer: Renderer, name: String): Material? = makeMaterial(renderer, name)?.also { releaseUploadedImages(name) }

    // A releasable model's images go once a material is made from them; loadMaterial reads the model again first.
    private fun releaseUploadedImages(name: String) {
        if (!name.startsWith(GLTF_MATERIAL_PREFIX)) return
        val key = name.removePrefix(GLTF_MATERIAL_PREFIX)
        val path = materialModelPath(key)
        if (!releases.isReleasable(path)) return
        val loaded = loadedMaterials[key]
        // Every image, not only the first: short-circuit `||` would stop at the first one released.
        var released = false
        skinnedPartTextures[key]?.let { if (it.releaseImageData()) released = true }
        loaded?.texture?.let { if (it.releaseImageData()) released = true }
        if (releasePbrImageData(skinnedPartPbr[key])) released = true
        if (releasePbrImageData(loaded?.pbrImages)) released = true
        if (released) {
            releases.releasedMaterials += key
            // Drop raw image bytes still pinned on the skinned scene/parts now that every texture has been extracted.
            loadedScenes[path]?.let { loadedScenes[path] = it.withoutImageBytes() }
            loadedParts[path]?.let { loadedParts[path] = it.map(GltfPart::withoutImageBytes) }
        }
    }

    private fun makeMaterial(renderer: Renderer, name: String): Material? = when {
        name == "skinned-material" -> renderer.createMaterial(SkinnedUniformLayout)
        name.startsWith("gltf-material:") && name.removePrefix("gltf-material:") in skinnedPartTextures ->
            name.removePrefix("gltf-material:").let { key ->
                renderer.imageMaterialOrPlain(name, SkinnedUniformLayout.total) {
                    createImageMaterial(skinnedPartTextures.getValue(key), TextureFiltering.Linear, SkinnedUniformLayout.total, skinnedPartPbr[key], label = name)
                }
            }
        name.startsWith("gltf-material:") -> {
            val key = name.removePrefix("gltf-material:")
            loadedMaterials[key]?.let { loaded ->
                renderer.imageMaterialOrPlain(name, TexturedUniformLayout.total) {
                    createImageMaterial(loaded.texture, TextureFiltering.Linear, TexturedUniformLayout.total, loaded.pbrImages, label = name)
                }
            } ?: key.takeIf { it in untexturedMaterials }?.let {
                renderer.createMaterial(LitShadowUniformLayout)
            } ?: fallbackUntexturedMaterial(renderer, key)
        }
        else -> null
    }

    /**
     * When [preloadMaterials] failed (for example, low-memory texture decode failure) while geometry still
     * preloaded into [loadedScenes] or [loadedStaticMeshes], resolve the expected `gltf-material:` slot to a
     * plain untextured material matching the mesh's vertex format instead of returning null and throwing on spawn.
     */
    private fun fallbackUntexturedMaterial(renderer: Renderer, key: String): Material? {
        val path = materialModelPath(key)
        return if (path in loadedScenes) {
            when (val part = part("$PRIMITIVE_MESH_PREFIX$key")) {
                is GltfPart.Skinned -> if (part.textured) {
                    renderer.createMaterial(texture = PLAIN_TEXTURE, uniformFloatCount = SkinnedUniformLayout.total)
                } else {
                    renderer.createMaterial(SkinnedUniformLayout)
                }
                is GltfPart.Static -> renderer.createMaterial(LitShadowUniformLayout)
                null -> null
            }
        } else {
            val staticMesh = loadedStaticMeshes[key] ?: loadedStaticMeshes[path]
            when (staticMesh?.format) {
                null -> null
                VertexFormat.PositionNormalColorUv ->
                    renderer.createMaterial(texture = PLAIN_TEXTURE, uniformFloatCount = TexturedUniformLayout.total)
                else -> renderer.createMaterial(LitShadowUniformLayout)
            }
        }
    }

    /**
     * [image], or a material of [uniformFloatCount] floats with a white texture when [image] throws: a
     * decoder or transcoder reports a bad file in its own [Exception], and the scene that draws [name]
     * must still load.
     */
    // TooGenericExceptionCaught: whatever an image throws as it is uploaded, only its own material fails.
    @Suppress("TooGenericExceptionCaught")
    private fun Renderer.imageMaterialOrPlain(name: String, uniformFloatCount: Int, image: Renderer.() -> Material): Material = try {
        image()
    } catch (failure: Exception) {
        // Do not let a plain-white fallback share a cache slot with valid materials of the same digest.
        if (name.startsWith("gltf-material:")) materialContentKeys.remove(name.removePrefix("gltf-material:"))
        log.warn { "Drawing '$name' untextured: its image failed to upload (${failure.message})" }
        createMaterial(texture = PLAIN_TEXTURE, uniformFloatCount = uniformFloatCount)
    }

    private val materialDefaults = HashMap<String, PbrMaterial>()
    private val skinnedPartDefaults = HashMap<String, PbrMaterial>()

    /** A glTF material's own factors and alpha mode, one shared instance per material. */
    override fun materialDefaults(name: String): PbrMaterial? {
        val path = name.takeIf { it.startsWith("gltf-material:") }?.removePrefix("gltf-material:")
        val parameters = path?.let { loadedMaterials[it]?.parameters ?: untexturedMaterials[it] } ?: return null
        return materialDefaults.getOrPut(path) { parameters.toPbrMaterial() }
    }

    /**
     * A skinned part's own factors, one shared instance per part. A part is told apart by its mesh:
     * the untextured ones all draw with the one `skinned-material`, so the material name alone
     * cannot say whose factors to use. Anything that is not a skinned part, a static one included,
     * falls back to its material's.
     */
    override fun materialDefaults(mesh: String, material: String): PbrMaterial? {
        val parameters = skinnedPartParameters(mesh) ?: return materialDefaults(material)
        return skinnedPartDefaults.getOrPut(mesh) { parameters.toPbrMaterial() }
    }

    override fun defaultCullMode(mesh: String, material: String): CullMode? =
        loadedCullModes[mesh]
            ?: lodLevels.takeIf { it.isLevelKey(mesh) }?.baseKey(mesh)?.let { loadedCullModes[it] }
            ?: material.takeIf { it.startsWith("gltf-material:") }
                ?.removePrefix("gltf-material:")
                ?.let { loadedMaterials[it]?.parameters?.cullMode ?: untexturedMaterials[it]?.cullMode }

    private fun skinnedPartParameters(mesh: String): GltfMaterialParameters? {
        if (part(mesh) !is GltfPart.Skinned) return null
        return loadedMaterialSlots[modelPath(mesh)]?.firstOrNull { it.mesh == mesh }?.parameters
    }

    /** Device-scaled skinned-scene retention defaults for [GltfAssetResolver]. */
    companion object {
        /** Default skinned-scene LRU ceiling for low-RAM / 4 GB devices. */
        const val LOW_RAM_MAX_RETAINED_SCENES: Int = GltfSceneRetention.LOW_RAM_MAX_RETAINED_SCENES

        /** Default skinned-scene LRU ceiling for devices with more than 4 GB RAM. */
        const val DEFAULT_MAX_RETAINED_SCENES: Int = GltfSceneRetention.DEFAULT_MAX_RETAINED_SCENES

        /** Returns the recommended skinned-scene cache limit for [profile]. */
        fun defaultMaxRetainedScenes(profile: DeviceProfile = readDeviceProfile()): Int =
            GltfSceneRetention.defaultMaxRetainedScenes(profile)
    }
}

private val log = Logger("scene.gltf")

internal const val PRIMITIVE_MESH_PREFIX = "gltf-primitive:"
private const val GLTF_MATERIAL_PREFIX = "gltf-material:"
private const val UNTEXTURED_MATERIAL = "lit-shadow"
private const val MAX_MATERIAL_DECODE_IMAGES = 5

// What a material whose image fails to upload draws: white, so the model's base colour factor shows as it is.
private val PLAIN_TEXTURE = TextureAsset(byteArrayOf(-1, -1, -1, -1), 1, 1)

/**
 * Associates a primitive mesh with its bound glTF material and parameters.
 *
 * @property mesh Mesh identifier for the primitive part.
 * @property material Material key bound to the primitive mesh.
 * @property parameters PBR material parameters applied to this primitive slot, or null if default.
 * @property doubleSided Whether the primitive's glTF material disables back-face culling.
 */
data class GltfMaterialSlot(
    val mesh: String,
    val material: String,
    val parameters: GltfMaterialParameters?,
    val doubleSided: Boolean = false,
) {
    /** [GltfMaterialSlot] before [doubleSided]: hidden, kept for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        mesh: String,
        material: String,
        parameters: GltfMaterialParameters?,
    ) : this(mesh, material, parameters)

    /** [copy] before [doubleSided]: hidden, kept for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        mesh: String = this.mesh,
        material: String = this.material,
        parameters: GltfMaterialParameters? = this.parameters,
    ): GltfMaterialSlot = copy(mesh, material, parameters, this.doubleSided)

    /** Rasterizer cull mode matching [doubleSided]: [CullMode.Back] when single-sided, [CullMode.None] when double-sided. */
    val cullMode: CullMode get() = doubleSided.toCullMode()
}

/**
 * PBR material rendering parameters extracted from a glTF material definition.
 *
 * @property metallic Metallic factor normalized in `[0f, 1f]`.
 * @property roughness Roughness factor normalized in `[0f, 1f]`.
 * @property baseColorFactor Multiplier applied to the base color texture or vertex colors.
 * @property emissiveFactor Color emitted by the surface independently of light sources.
 * @property alphaMode Alpha blending mode specifying how transparency is calculated.
 * @property doubleSided Whether the material disables back-face culling (`false` per glTF 2.0 when omitted).
 */
data class GltfMaterialParameters(
    val metallic: Float,
    val roughness: Float,
    val baseColorFactor: Color,
    val emissiveFactor: Color,
    val alphaMode: AlphaMode,
    val doubleSided: Boolean = false,
) {
    /** [GltfMaterialParameters] before [doubleSided]: hidden, kept for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    constructor(
        metallic: Float,
        roughness: Float,
        baseColorFactor: Color,
        emissiveFactor: Color,
        alphaMode: AlphaMode,
    ) : this(metallic, roughness, baseColorFactor, emissiveFactor, alphaMode)

    /** [copy] before [doubleSided]: hidden, kept for binary compatibility. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    fun copy(
        metallic: Float = this.metallic,
        roughness: Float = this.roughness,
        baseColorFactor: Color = this.baseColorFactor,
        emissiveFactor: Color = this.emissiveFactor,
        alphaMode: AlphaMode = this.alphaMode,
    ): GltfMaterialParameters = copy(metallic, roughness, baseColorFactor, emissiveFactor, alphaMode, this.doubleSided)

    /** Rasterizer cull mode matching [doubleSided]: [CullMode.Back] when single-sided, [CullMode.None] when double-sided. */
    val cullMode: CullMode get() = doubleSided.toCullMode()
}

private fun Boolean.toCullMode(): CullMode = if (this) CullMode.None else CullMode.Back

private fun isModelCullKey(key: String, path: String): Boolean =
    key == path || key.startsWith("$path#") || key.startsWith("$PRIMITIVE_MESH_PREFIX$path#")

private fun LoadedScene.defaultCullMode(): CullMode? {
    val primitives = meshes.flatMap { it.primitives }
    if (primitives.isEmpty()) return null
    return primitives.any { it.doubleSided }.toCullMode()
}

// The images stay for as long as the resolver keeps the model. In a browser each is the decoded
// ImageBitmap a WebGPU material copies. Anywhere else it is the image file's bytes, with the decoded
// pixels beside them only until the first material is made (asReleasingGpuImageSource).
private data class LoadedGltfMaterial(
    val texture: GpuImageSource,
    val pbrImages: PbrImageSet?,
    val parameters: GltfMaterialParameters,
    val contentKey: String,
)

private suspend fun LoadedPrimitive.toLoadedMaterial(
    decodeTexture: suspend (ByteArray, String) -> GpuImageSource,
): LoadedGltfMaterial? {
    val baseColorBytes = baseColorImageBytes ?: return null
    val baseColorDigest = imageDigest(baseColorBytes)
    val mrDigest = metallicRoughnessImageBytes?.let(::imageDigest)
    val normalDigest = normalImageBytes?.let(::imageDigest)
    val occlusionDigest = occlusionImageBytes?.let(::imageDigest)
    val emissiveDigest = emissiveImageBytes?.let(::imageDigest)
    val pbrImages = PbrImageSet(
        metallicRoughness = metallicRoughnessImageBytes?.let { decodeTexture(it, checkNotNull(mrDigest)) },
        normal = normalImageBytes?.let { decodeTexture(it, checkNotNull(normalDigest)) },
        occlusion = occlusionImageBytes?.let { decodeTexture(it, checkNotNull(occlusionDigest)) },
        emissive = emissiveImageBytes?.let { decodeTexture(it, checkNotNull(emissiveDigest)) },
    )
    return LoadedGltfMaterial(
        texture = decodeTexture(baseColorBytes, baseColorDigest),
        pbrImages = pbrImages.takeUnless { it.isEmpty },
        parameters = toMaterialParameters(),
        contentKey = gltfMaterialContentKey(
            uniformFloatCount = TexturedUniformLayout.total,
            filtering = TextureFiltering.Linear,
            baseColorDigest = baseColorDigest,
            metallicRoughnessDigest = mrDigest,
            normalDigest = normalDigest,
            occlusionDigest = occlusionDigest,
            emissiveDigest = emissiveDigest,
        ),
    )
}

/** One drawable piece of a skinned model: deformed by the model's pose, or fixed in place. */
internal sealed interface GltfPart {
    /** A primitive drawn with the joint palette: a skinned mesh's, or a rigid node's bound to its joint. */
    class Skinned(val mesh: GltfMesh, val textured: Boolean = mesh.isTextured) : GltfPart

    /** A rigid node's primitive that no joint carries, at its node's rest transform. */
    class Static(val primitive: LoadedPrimitive) : GltfPart
}

/**
 * The model's parts, in the order [GltfAssetResolver] numbers them: each skinned node's first
 * primitive, then those nodes' other primitives, then each rigid node's. Every skinned part draws
 * with the first skin's palette, so a rigid node is bound into that skin; none for a file with no
 * skinned node, which a static model's slots draw instead.
 */
private fun LoadedSkinnedScene.parts(): List<GltfPart> {
    val first = skinnedNodes.firstOrNull() ?: return emptyList()
    val skin = skins[first.skinIndex]
    val firstPrimitives = skinnedNodes.map { GltfPart.Skinned(primitives[it.meshIndex].first()) }
    val otherPrimitives = skinnedNodes.flatMap { node -> primitives[node.meshIndex].drop(1).map { GltfPart.Skinned(it) } }
    val rigid = rigidNodes.flatMap { node ->
        bindRigidNode(node, skin)?.map { GltfPart.Skinned(it) }
            ?: restTransform(node.boneIndex).let { rest -> primitives[node.meshIndex].map { GltfPart.Static(it.toLoadedPrimitive(rest)) } }
    }
    return firstPrimitives + otherPrimitives + rigid
}

private val GltfMesh.isTextured: Boolean get() = uvs != null && baseColorImageBytes != null

/** The skinned scene in a `.gltf` or `.glb` [bytes], or null when this parser cannot skin it. */
private fun parseSkinnedScene(bytes: ByteArray, external: Map<String, ByteArray>): LoadedSkinnedScene? =
    if (bytes.isGlb()) {
        runCatching { GltfParser.parseSkinned(bytes, external) }.getOrNull()
    } else {
        runCatching { GltfParser.parseSkinned(bytes.decodeToString(), external) }.getOrNull()
    }

private fun parseStaticScene(bytes: ByteArray, external: Map<String, ByteArray>): LoadedScene =
    if (bytes.isGlb()) GltfParser.parseScene(bytes, external) else GltfParser.parseScene(bytes.decodeToString().toEmbeddedGlb(), external)

/**
 * Reads the model at [path] from [source] as a [LoadedScene]: a `.glb`, or a `.gltf` with its `.bin`
 * and image sidecars, which are resolved next to it.
 */
suspend fun readGltfScene(path: String, source: AssetSource): LoadedScene =
    parseGltfScene(path, source.read(AssetPath(path)).getOrThrow(), source)

private suspend fun parseGltfScene(path: String, bytes: ByteArray, source: AssetSource): LoadedScene =
    if (bytes.isGlb()) {
        val external = GltfParser.loadExternalResources(bytes, AssetPath(path), source).getOrDefault(emptyMap())
        GltfParser.parseScene(bytes, external)
    } else {
        val json = bytes.decodeToString()
        GltfParser.parseScene(json.toEmbeddedGlb(), GltfParser.loadExternalResources(json, AssetPath(path), source).getOrThrow())
    }

private fun ByteArray.isGlb(): Boolean =
    size >= 4 &&
        this[0] == 'g'.code.toByte() &&
        this[1] == 'l'.code.toByte() &&
        this[2] == 'T'.code.toByte() &&
        this[3] == 'F'.code.toByte()
