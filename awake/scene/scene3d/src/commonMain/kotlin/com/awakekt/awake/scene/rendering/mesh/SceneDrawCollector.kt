/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.mesh

import com.awakekt.awake.core.geometry.VertexFormat
import com.awakekt.awake.core.math.Aabb
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.core.pool.ScratchPool
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.command.NO_MASK_LAYER
import com.awakekt.awake.render.material.Material
import com.awakekt.awake.render.mesh.Mesh
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.uniforms.DEFAULT_BASE_COLOR_FACTOR
import com.awakekt.awake.render.passes.uniforms.DEFAULT_EMISSIVE_FACTOR
import com.awakekt.awake.render.passes.uniforms.DEFAULT_METALLIC_FACTOR
import com.awakekt.awake.render.passes.uniforms.DEFAULT_ROUGHNESS_FACTOR
import com.awakekt.awake.render.passes.uniforms.TextureAnimation
import com.awakekt.awake.render.passes.uniforms.pbrMaterialFloats
import com.awakekt.awake.render.passes.uniforms.skinnedMaterialFloats
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import com.awakekt.awake.render.renderer.SkinnedMaterialLayout
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.rendering.animation.ModularCharacterComponent
import com.awakekt.awake.scene.rendering.animation.SkinnedPose
import com.awakekt.awake.scene.rendering.camera.Camera
import com.awakekt.awake.scene.rendering.outline.Outlined
import com.awakekt.awake.scene.rendering.spatial.CullVerdict
import com.awakekt.awake.scene.rendering.spatial.FrameCulling
import com.awakekt.awake.scene.rendering.spatial.SceneCullingCompiler
import kotlin.math.sqrt

/** Extracts authored 3D mesh families into backend-neutral draw packets in scene order. */
internal class SceneDrawCollector(
    private val cullingCompiler: SceneCullingCompiler,
) {
    /**
     * Reused every frame, so they keep the capacity the scene grew them to: a fresh list grew
     * by copying, sixteen times over for 50,000 entities.
     *
     * The commands in them, and the scratch bounds, matrices and tinted joint palettes those
     * reference, are pooled too. Each of the two collect calls owns its own pools and rewinds them
     * as it starts, so a list is valid until the next call to the method that produced it, whatever
     * order the two are called in. The planner copies what it needs out straight away.
     */
    private val beforeParticles = ArrayList<RenderDrawCommand>()
    private val afterParticles = ArrayList<RenderDrawCommand>()

    private val beforeCommands = ScratchPool(::createEmptyDrawCommand)
    private val beforeAabbs = ScratchPool(::createScratchAabb)
    private val beforeMatrices = ScratchPool(::Mat4)
    private val beforeInstanceModels = ScratchPool { ArrayList<Mat4>() }
    private val beforeInstancePalettes = ScratchPool { ArrayList<FloatArray>() }
    private val scratchInstanceAabb = createScratchAabb()

    /**
     * One per tinted skinned draw, not one per pose: a model's parts share their pose, each with
     * its own factors, and a buffer the pose kept was rewritten by every part, so they all drew in
     * the last one's colour.
     */
    private val beforeTints = ScratchPool { FloatArray(SkinnedMaterialLayout.total) }

    private val afterCommands = ScratchPool(::createEmptyDrawCommand)
    private val afterAabbs = ScratchPool(::createScratchAabb)

    /**
     * Families and component type ids, resolved once for a world and generation: looking a type
     * up by class is a hash lookup, paid per entity otherwise. [World.clear] keeps the instance
     * but forgets every type id and family, so a world alone does not identify what is cached.
     */
    private var resolved: WorldResolution? = null

    /** Picks every [LodGroup]'s level once a frame, before any draw reads it. */
    private val lodSelection = LodSelectionPass()
    private val detailPins = DetailPins()

    /** Bounds for a renderer added without them, from its mesh, so it is culled too. */
    private val boundsFallback = MeshBoundsFallback()

    /** An animated texture on an entity with no [PbrMaterial]: glTF's default factors, packed once per animation. */
    private val defaultFactorsByAnimation = HashMap<TextureAnimation, FloatArray>()

    fun collectBeforeParticles(
        world: World,
        culling: FrameCulling,
        elapsedTimeSeconds: Float,
    ): List<RenderDrawCommand> {
        val drawCalls = beforeParticles
        drawCalls.clear()
        beforeCommands.reset()
        beforeAabbs.reset()
        beforeMatrices.reset()
        beforeTints.reset()
        beforeInstanceModels.reset()
        beforeInstancePalettes.reset()

        boundsFallback.attach(world)
        val resolution = resolve(world)
        val lodStore = world.componentStore<LodGroup>(resolution.lodType)
        val boundsStore = world.componentStore<MeshBounds>(resolution.boundsType)
        lodSelection.select(resolution.lodFamily, lodStore, boundsStore, culling.camera.lens, detailPins.attach(world))
        val poseStore = world.componentStore<SkinnedPose>(resolution.poseType)
        val pbrStore = world.componentStore<PbrMaterial>(resolution.pbrType)
        val animationStore = world.componentStore<TextureAnimation>(resolution.animationType)
        val outlineStore = world.componentStore<Outlined>(resolution.outlineType)
        val fadeStore = world.componentStore<DitherFade>(resolution.fadeType)
        val depositMaskStore = world.componentStore<SurfaceDepositMask>(resolution.depositMaskType)

        resolution.meshFamily.forEach { entity, transform, meshRenderer ->
            // Hidden, or past its own draw distance: drawn nowhere, its shadow included.
            if (!meshRenderer.visible || meshRenderer.beyondDrawDistance(culling.camera, transform)) {
                // Hidden is drawn nowhere, as culled is: its model keeps its clock but isn't posed. Without
                // this a hidden skinned model counted as one no renderer looked at, posed every frame.
                poseStore?.get(entity)?.culled = true
                return@forEach
            }
            // Culling first, before this entity's uniforms are gathered: that work is wasted on
            // something about to be discarded, and this is the one ordering the loop can get wrong
            // for free.
            val bounds = boundsStore?.get(entity)
            // A transparent mesh never casts (the shadow pass keeps only opaque draws), and nor
            // does one that opted out, so the camera alone decides either.
            val casts = meshRenderer.castsShadows && !meshRenderer.transparent
            val verdict = when {
                bounds == null -> CullVerdict.Visible
                // A billboard turns with each view, so its authored box does not describe it: the
                // sphere it turns in does. One that casts is kept, as before, for the shadow maps.
                meshRenderer.billboard ->
                    if (casts || cullingCompiler.billboardInView(transform, bounds, culling)) CullVerdict.Visible else CullVerdict.Culled
                else -> cullingCompiler.classify(entity.id, transform, bounds, culling, castsShadows = casts)
            }
            if (verdict == CullVerdict.Culled) {
                poseStore?.get(entity)?.culled = true
                return@forEach
            }
            // An entity's mesh format decides which pipeline draws it (see Renderer
            // .pipelinesByFormat) -- extraUniformFloats only matters for a format whose
            // shader reads it (a skinned mesh's joint palette); every other format ignores
            // an empty array the same way it always has.
            //
            // Drawn for shadows alone still counts as drawn: the shadow shows the pose, so it has
            // to be the current one.
            val pose = poseStore?.get(entity)
            if (pose != null) {
                pose.drawn = true
                // For AnimationSystem's optional distance-based update rate; free alongside the draw.
                pose.cameraDistance = cameraDistanceOf(culling.camera, transform)
            }
            // The entity's own material wins; otherwise the factors its material was authored with.
            val pbr = pbrStore?.get(entity) ?: meshRenderer.defaultMaterial
            val animation = animationStore?.get(entity)
            val extras = when {
                pose != null -> if (pbr != null) pose.tintedBy(pbr, beforeTints.obtain()) else pose.jointPalette
                // One shared layout serves both the primary and textured pipelines. Which
                // pipeline reads it is a backend concern, not this system's.
                pbr != null -> pbr.packedFloats(animation ?: TextureAnimation.None)
                animation != null -> defaultFactorsByAnimation.getOrPut(animation) {
                    pbrMaterialFloats(
                        DEFAULT_METALLIC_FACTOR,
                        DEFAULT_ROUGHNESS_FACTOR,
                        DEFAULT_BASE_COLOR_FACTOR,
                        DEFAULT_EMISSIVE_FACTOR,
                        animation,
                    )
                }

                else -> EMPTY_DRAW_EXTRAS
            }
            // An LodGroup on the entity picks which of its levels this renderer draws, and which casts.
            val lod = lodStore?.get(entity)?.takeIf { it.activeLevel >= 0 }
            val shadowMesh = lod?.takeIf { casts && it.shadowLevel != it.activeLevel }?.let { it.levels[it.shadowLevel].mesh }
            val command = beforeCommands.obtainCommand(
                mesh = lod?.levels?.get(lod.activeLevel)?.mesh ?: meshRenderer.mesh,
                material = meshRenderer.material,
                model = if (meshRenderer.billboard) {
                    billboardMatrix(transform.worldMatrix, culling.camera.lens, beforeMatrices.obtain())
                } else {
                    transform.worldMatrix
                },
                extraUniformFloats = extras,
                vertexAnimation = meshRenderer.vertexAnimation,
                timeSeconds = elapsedTimeSeconds,
                cullMode = meshRenderer.cullMode,
                alphaMode = pbr?.alphaMode ?: AlphaMode.Opaque,
                alphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                transparent = meshRenderer.transparent,
                additive = meshRenderer.additive,
                shadowsOnly = verdict == CullVerdict.ShadowOnly,
                worldBounds = bounds?.writeWorldBounds(transform, beforeAabbs.obtain()),
                maskLayer = outlineStore?.get(entity)?.set ?: NO_MASK_LAYER,
                castsShadows = casts && shadowMesh == null,
                // Unlit colour reaches the target as stored, so no covering such as fog paints over it.
                exemptFromCoverings = pbr?.unlit == true,
                instanceModels = null,
                instanceJointPalettes = null,
                instanceColors = null,
                instanceFrames = null,
            )
            fadeStore?.get(entity)?.let { command.fadeOpacity = it.opacity }
            depositMaskStore?.get(entity)?.let {
                command.surfaceDepositScale = it.scale
                command.surfaceDepositSeed = it.seed
            }
            if (pose != null) {
                command.skinnedPaletteMetadata = pose.syncPaletteMetadata()
            }
            if (verdict != CullVerdict.ShadowOnly || shadowMesh == null) drawCalls.add(command)
            if (shadowMesh != null) drawCalls.add(beforeCommands.shadowTwin(command, shadowMesh, command.material))
        }
        // Per-instance frustum, occlusion, and shadow-caster culling for static instanced batches.
        // Bounded meshes emit tightly bounded visible and shadow-only slices (zero draws when all
        // instances are culled); unbounded meshes stay conservative and draw all copies.
        resolution.instancedFamily.forEach { _, instanced ->
            collectInstancedBatch(
                drawCalls = drawCalls,
                mesh = instanced.mesh,
                material = instanced.material,
                transforms = instanced.transforms,
                jointPalettes = null,
                culling = culling,
            )
        }
        // Animated counterpart: filters both instance transforms and joint palettes index-for-index.
        resolution.instancedSkinnedFamily.forEach { _, instanced ->
            collectInstancedBatch(
                drawCalls = drawCalls,
                mesh = instanced.mesh,
                material = instanced.material,
                transforms = instanced.transforms,
                jointPalettes = instanced.jointPalettes,
                culling = culling,
            )
        }
        // Modular character loop: all equipped visible slots on an entity are drawn using the
        // entity's transform and shared SkinnedPose joint palette without requiring dummy child entities.
        resolution.modularFamily.forEach { entity, transform, modularCharacter ->
            if (!modularCharacter.isVisible) {
                poseStore?.get(entity)?.culled = true
                return@forEach
            }
            val bounds = boundsStore?.get(entity)
            val casts = modularCharacter.castsShadows
            val verdict = if (bounds == null) {
                CullVerdict.Visible
            } else {
                cullingCompiler.classify(entity.id, transform, bounds, culling, castsShadows = casts)
            }
            if (verdict == CullVerdict.Culled) {
                poseStore?.get(entity)?.culled = true
                return@forEach
            }

            val pose = poseStore?.get(entity)
            if (pose != null) {
                pose.drawn = true
                pose.cameraDistance = cameraDistanceOf(culling.camera, transform)
            }
            val pbr = pbrStore?.get(entity)
            val extras = if (pose == null) {
                EMPTY_DRAW_EXTRAS
            } else {
                if (pbr != null) pose.tintedBy(pbr, beforeTints.obtain()) else pose.jointPalette
            }

            // By index: iterating the slot map would allocate an iterator for every character.
            for (slotIndex in 0 until modularCharacter.slotCount) {
                val slot = modularCharacter.slotAt(slotIndex)
                if (!slot.isVisible) continue
                val command = beforeCommands.obtainCommand(
                    mesh = slot.mesh,
                    material = slot.material,
                    model = transform.worldMatrix,
                    extraUniformFloats = extras,
                    timeSeconds = elapsedTimeSeconds,
                    shadowsOnly = verdict == CullVerdict.ShadowOnly,
                    worldBounds = bounds?.writeWorldBounds(transform, beforeAabbs.obtain()),
                    maskLayer = outlineStore?.get(entity)?.set ?: NO_MASK_LAYER,
                    castsShadows = casts,
                    exemptFromCoverings = pose != null && pbr?.unlit == true,
                    vertexAnimation = NO_VERTEX_ANIMATION,
                    instanceModels = null,
                    instanceJointPalettes = null,
                    instanceColors = null,
                    instanceFrames = null,
                    cullMode = CullMode.None,
                    alphaMode = AlphaMode.Opaque,
                    alphaCutoff = 0.5f,
                    transparent = false,
                    additive = false,
                )
                fadeStore?.get(entity)?.let { command.fadeOpacity = it.opacity }
                depositMaskStore?.get(entity)?.let {
                    command.surfaceDepositScale = it.scale
                    command.surfaceDepositSeed = it.seed
                }
                if (pose != null) {
                    command.skinnedPaletteMetadata = pose.syncPaletteMetadata()
                }
                drawCalls.add(command)
            }
        }
        return drawCalls
    }

    fun collectAfterParticles(world: World, culling: FrameCulling, camera: Camera): List<RenderDrawCommand> {
        val drawCalls = afterParticles
        drawCalls.clear()
        afterCommands.reset()
        afterAabbs.reset()

        val resolution = resolve(world)
        val boundsStore = world.componentStore<MeshBounds>(resolution.boundsType)

        // LodGroup picks ONE level's mesh/material by distance to the camera eye -- see that
        // component's own doc comment for why an entity carries this instead of MeshRenderer,
        // not both. LOD selects detail, it doesn't cull -- MeshBounds/frustum culling still
        // applies on top when present.
        // A group that drives a MeshRenderer drew through it, in collectBeforeParticles.
        val rendererStore = world.componentStore<MeshRenderer>(resolution.rendererType)
        resolution.lodFamily.forEach { entity, transform, lodGroup ->
            if (rendererStore?.get(entity) != null) return@forEach
            val level = if (lodSelection.selectedThisFrame(lodGroup)) {
                lodGroup.levels[lodGroup.activeLevel]
            } else {
                val eye = camera.lens.eye
                val dx = transform.worldMatrix.m03 - eye.x
                val dy = transform.worldMatrix.m13 - eye.y
                val dz = transform.worldMatrix.m23 - eye.z
                // Selection remembers what it drew last frame -- see LodGroup.selectLevel for why a
                // bare threshold flickers for an entity parked near one.
                lodGroup.selectLevel(sqrt(dx * dx + dy * dy + dz * dz))
            }

            val bounds = boundsStore?.get(entity)
            val shadowLevel = lodGroup.levels[lodGroup.shadowLevel.coerceAtLeast(0)]
            val coarserShadow = lodGroup.castsShadows && shadowLevel !== level
            val casts = lodGroup.castsShadows
            val verdict = if (bounds == null) {
                CullVerdict.Visible
            } else {
                cullingCompiler.classify(entity.id, transform, bounds, culling, castsShadows = casts)
            }
            if (verdict == CullVerdict.Culled) return@forEach
            val command = afterCommands.obtainCommand(
                mesh = level.mesh,
                material = level.material,
                model = transform.worldMatrix,
                shadowsOnly = verdict == CullVerdict.ShadowOnly,
                worldBounds = bounds?.writeWorldBounds(transform, afterAabbs.obtain()),
                castsShadows = casts && !coarserShadow,
                extraUniformFloats = EMPTY_DRAW_EXTRAS,
                vertexAnimation = NO_VERTEX_ANIMATION,
                timeSeconds = 0f,
                instanceModels = null,
                instanceJointPalettes = null,
                instanceColors = null,
                instanceFrames = null,
                cullMode = CullMode.None,
                alphaMode = AlphaMode.Opaque,
                alphaCutoff = 0.5f,
                transparent = false,
                additive = false,
                maskLayer = NO_MASK_LAYER,
                exemptFromCoverings = false,
            )
            if (verdict != CullVerdict.ShadowOnly || !coarserShadow) drawCalls.add(command)
            if (coarserShadow) drawCalls.add(afterCommands.shadowTwin(command, shadowLevel.mesh, shadowLevel.material))
        }

        return drawCalls
    }

    @Suppress("LongParameterList")
    private fun collectInstancedBatch(
        drawCalls: MutableList<RenderDrawCommand>,
        mesh: Mesh,
        material: Material,
        transforms: List<Mat4>,
        jointPalettes: List<FloatArray>?,
        culling: FrameCulling,
    ) {
        if (transforms.isEmpty()) return
        val localBounds = mesh.localBounds
        if (localBounds == null) {
            addInstancedCommand(drawCalls, mesh, material, transforms, jointPalettes, shadowsOnly = false, worldBounds = null)
            return
        }
        val visible = InstancedBucket(obtainCleared(beforeInstanceModels), jointPalettes?.let { obtainCleared(beforeInstancePalettes) })
        var shadow: InstancedBucket? = null
        for (i in transforms.indices) {
            val matrix = transforms[i]
            val palette = jointPalettes?.get(i)
            when (cullingCompiler.classifyInstance(localBounds, matrix, culling, castsShadows = true, scratchInstanceAabb)) {
                CullVerdict.Visible -> recordInstance(visible, matrix, palette)
                CullVerdict.ShadowOnly -> {
                    val target = shadow ?: InstancedBucket(
                        obtainCleared(beforeInstanceModels),
                        jointPalettes?.let { obtainCleared(beforeInstancePalettes) },
                    ).also { shadow = it }
                    recordInstance(target, matrix, palette)
                }
                CullVerdict.Culled -> Unit
            }
        }
        if (visible.models.isNotEmpty()) {
            addInstancedCommand(drawCalls, mesh, material, visible.models, visible.palettes, shadowsOnly = false, worldBounds = visible.bounds)
        }
        shadow?.let {
            addInstancedCommand(drawCalls, mesh, material, it.models, it.palettes, shadowsOnly = true, worldBounds = it.bounds)
        }
    }

    private fun recordInstance(bucket: InstancedBucket, matrix: Mat4, palette: FloatArray?) {
        bucket.models.add(matrix)
        if (palette != null) bucket.palettes?.add(palette)
        bucket.bounds = expandBatchBounds(bucket.bounds, scratchInstanceAabb)
    }

    private class InstancedBucket(
        val models: ArrayList<Mat4>,
        val palettes: ArrayList<FloatArray>?,
        var bounds: Aabb? = null,
    )

    private fun <T> obtainCleared(pool: ScratchPool<ArrayList<T>>): ArrayList<T> =
        pool.obtain().also { it.clear() }

    private fun expandBatchBounds(existing: Aabb?, instanceBox: Aabb): Aabb {
        if (existing == null) {
            return beforeAabbs.obtain().also {
                it.min.set(instanceBox.min.x, instanceBox.min.y, instanceBox.min.z)
                it.max.set(instanceBox.max.x, instanceBox.max.y, instanceBox.max.z)
            }
        }
        if (instanceBox.min.x < existing.min.x) existing.min.x = instanceBox.min.x
        if (instanceBox.min.y < existing.min.y) existing.min.y = instanceBox.min.y
        if (instanceBox.min.z < existing.min.z) existing.min.z = instanceBox.min.z
        if (instanceBox.max.x > existing.max.x) existing.max.x = instanceBox.max.x
        if (instanceBox.max.y > existing.max.y) existing.max.y = instanceBox.max.y
        if (instanceBox.max.z > existing.max.z) existing.max.z = instanceBox.max.z
        return existing
    }

    @Suppress("LongParameterList")
    private fun addInstancedCommand(
        drawCalls: MutableList<RenderDrawCommand>,
        mesh: Mesh,
        material: Material,
        instanceModels: List<Mat4>,
        instanceJointPalettes: List<FloatArray>?,
        shadowsOnly: Boolean,
        worldBounds: Aabb?,
    ) {
        drawCalls.add(
            beforeCommands.obtainCommand(
                mesh = mesh,
                material = material,
                model = IDENTITY_MATRIX,
                instanceModels = instanceModels,
                instanceJointPalettes = instanceJointPalettes,
                extraUniformFloats = EMPTY_DRAW_EXTRAS,
                vertexAnimation = NO_VERTEX_ANIMATION,
                timeSeconds = 0f,
                instanceColors = null,
                instanceFrames = null,
                cullMode = CullMode.None,
                alphaMode = AlphaMode.Opaque,
                alphaCutoff = 0.5f,
                transparent = false,
                shadowsOnly = shadowsOnly,
                worldBounds = worldBounds,
                additive = false,
                maskLayer = NO_MASK_LAYER,
                castsShadows = true,
                exemptFromCoverings = false,
            ),
        )
    }

    private fun resolve(world: World): WorldResolution {
        val current = resolved
        if (current != null && current.world === world && current.generation == world.generation) return current
        return WorldResolution(world).also { resolved = it }
    }

    /** What the collector looks up by type for one [world], valid while its [generation] is unchanged. */
    private class WorldResolution(val world: World) {
        val generation = world.generation

        val boundsType = world.typeId(MeshBounds::class)
        val poseType = world.typeId(SkinnedPose::class)
        val pbrType = world.typeId(PbrMaterial::class)
        val animationType = world.typeId(TextureAnimation::class)
        val outlineType = world.typeId(Outlined::class)
        val fadeType = world.typeId(DitherFade::class)
        val depositMaskType = world.typeId(SurfaceDepositMask::class)

        val meshFamily = world.family<Transform, MeshRenderer>()
        val instancedFamily = world.family<InstancedMeshRenderer>()
        val instancedSkinnedFamily = world.family<InstancedSkinnedMeshRenderer>()
        val modularFamily = world.family<Transform, ModularCharacterComponent>()
        val lodFamily = world.family<Transform, LodGroup>()
        val lodType = world.typeId(LodGroup::class)
        val rendererType = world.typeId(MeshRenderer::class)
    }

    @Suppress("LongParameterList")
    private fun ScratchPool<RenderDrawCommand>.obtainCommand(
        mesh: Mesh,
        material: Material,
        model: Mat4,
        extraUniformFloats: FloatArray,
        vertexAnimation: Vec3f,
        timeSeconds: Float,
        instanceModels: List<Mat4>?,
        instanceJointPalettes: List<FloatArray>?,
        instanceColors: List<Vec4>?,
        instanceFrames: List<Float>?,
        cullMode: CullMode,
        alphaMode: AlphaMode,
        alphaCutoff: Float,
        transparent: Boolean,
        shadowsOnly: Boolean,
        worldBounds: Aabb?,
        additive: Boolean,
        maskLayer: Int,
        castsShadows: Boolean,
        exemptFromCoverings: Boolean,
    ): RenderDrawCommand = obtain().set(
        mesh = mesh,
        material = material,
        model = model,
        extraUniformFloats = extraUniformFloats,
        vertexAnimation = vertexAnimation,
        timeSeconds = timeSeconds,
        instanceModels = instanceModels,
        instanceJointPalettes = instanceJointPalettes,
        instanceColors = instanceColors,
        instanceFrames = instanceFrames,
        cullMode = cullMode,
        alphaMode = alphaMode,
        alphaCutoff = alphaCutoff,
        transparent = transparent,
        shadowsOnly = shadowsOnly,
        worldBounds = worldBounds,
        additive = additive,
        sortOrder = 0,
        maskLayer = maskLayer,
        sortLayer = 0,
        castsShadows = castsShadows,
        exemptFromCoverings = exemptFromCoverings,
    )
}

private fun createScratchAabb(): Aabb = Aabb(Vec3f(0f, 0f, 0f), Vec3f(0f, 0f, 0f))

private fun createEmptyDrawCommand(): RenderDrawCommand = RenderDrawCommand(
    mesh = EMPTY_MESH,
    material = EMPTY_MATERIAL,
    model = IDENTITY_MATRIX,
)

private val EMPTY_MESH = object : Mesh {
    override val format = VertexFormat.PositionNormalColor
    override val sizeBytes = 0L
    override fun destroy() = Unit
}

private val EMPTY_MATERIAL = object : Material {
    override fun updateUniformBuffer(uniformFloats: FloatArray) = Unit
    override fun destroy() = Unit
}

/** Vec3f.ZERO builds a new vector on every read, so a draw with no vertex animation shares this one: nothing may write to it. */
private val NO_VERTEX_ANIMATION = Vec3f(0f, 0f, 0f)

/** Shared by every instanced draw, whose placement lives in `instanceModels`: nothing may write to it. */
private val IDENTITY_MATRIX = Mat4()

private val EMPTY_DRAW_EXTRAS = FloatArray(0)

/** World distance from [camera]'s eye to [transform]'s placement, for the pose's update rate. Allocation-free. */
private fun cameraDistanceOf(camera: Camera, transform: Transform): Float {
    val eye = camera.lens.eye
    val dx = transform.worldMatrix.m03 - eye.x
    val dy = transform.worldMatrix.m13 - eye.y
    val dz = transform.worldMatrix.m23 - eye.z
    return sqrt(dx * dx + dy * dy + dz * dz)
}

/** The pose's palette tinted by [material]'s factors, written into [into], a draw's own pooled buffer. */
private fun SkinnedPose.tintedBy(material: PbrMaterial, into: FloatArray): FloatArray = skinnedMaterialFloats(
    jointPalette,
    material.baseColorFactor,
    material.emissiveFactor,
    into = into,
    unlit = material.unlit,
    metallic = material.metallic,
    roughness = material.roughness,
    reflectance = material.reflectance,
)
