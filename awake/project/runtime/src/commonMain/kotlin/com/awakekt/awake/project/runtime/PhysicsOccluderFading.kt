/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.camera.OccluderFade
import com.awakekt.awake.core.camera.OccluderFader
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.CollisionLayers
import com.awakekt.awake.physics.HeightFieldShape
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.scene.controls.camera.ActiveCamera
import com.awakekt.awake.scene.controls.camera.CameraMode
import com.awakekt.awake.scene.controls.camera.CameraRig
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.physics.PhysicsBody
import com.awakekt.awake.scene.physics.PhysicsSystem
import com.awakekt.awake.scene.rendering.camera.Camera
import com.awakekt.awake.scene.rendering.mesh.DitherFade
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import kotlin.math.sqrt

/**
 * Fades what stands between the active third-person camera and its target, for a rig whose
 * `occluderFade` asks: each frame it casts rays from the eye to the target's feet, chest and head
 * against static bodies, and every body hit, other than terrain, is an occluder. An [OccluderFader]
 * eases each occluder's opacity, and this system writes it as a [DitherFade] on every mesh at or under
 * the occluder's node, removing the ones it added once the occluder is opaque again.
 *
 * A played project runs it after the camera when the scene has a physics world and a camera rig. A
 * host that runs its own systems adds it after its camera system, passing its [PhysicsSystem], which
 * knows which node each body is for.
 *
 * @param physics The world the rays are cast in.
 * @param bodies The system that built the scene's bodies, for which node a body is.
 */
class PhysicsOccluderFading(private val physics: PhysicsWorld, private val bodies: PhysicsSystem) : System {
    private val fader = OccluderFader<Entity>(onReleased = { occluderSetDirty = true })
    private var fadedMeshes = HashSet<Entity>()
    private var stillFaded = HashSet<Entity>()
    private val cachedOccluderMeshes = ArrayList<Entity>()
    private val castCache = OccluderCastCache()
    private val point = Vec3f()
    private val origin = Vec3f()
    private val direction = Vec3f()
    private var occluderSetDirty = false
    private var lastFaderSize = 0
    private var meshesRefreshFrames = 0

    /** How many occluders are faded, partly or fully. */
    val occluders: Int get() = fader.size

    override fun update(world: World, delta: Float) {
        var settings: OccluderFade? = null
        var activeCount = 0
        var firstCamera: Entity? = null
        var firstTargetEntity: Entity? = null
        var firstEye: Vec3f? = null
        var firstTarget: Transform? = null
        var firstRig: CameraRig? = null
        world.queryEach(CAMERA, CAMERA_RIG) { entity, camera, rig ->
            val fade = rig.occluderFade
            val targetEntity = rig.targetEntity
            val target = targetEntity?.let { world.get<Transform>(it) }
            if (fade != null && target != null && fades(world, entity, rig)) {
                activeCount++
                settings = fade
                if (activeCount == 1) {
                    firstCamera = entity
                    firstTargetEntity = targetEntity
                    firstEye = camera.lens.eye
                    firstTarget = target
                    firstRig = rig
                } else {
                    if (activeCount == 2) {
                        castCache.clear()
                        findOccluders(
                            world,
                            checkNotNull(firstEye),
                            checkNotNull(firstTarget),
                            checkNotNull(firstRig),
                        )
                    }
                    findOccluders(world, camera.lens.eye, target, rig)
                }
            }
        }
        val active = settings
        if (active == null) {
            castCache.clear()
            if (fader.size > 0) fader.clear()
        } else {
            if (activeCount == 1) {
                stepSingleCamera(
                    world,
                    checkNotNull(firstCamera),
                    checkNotNull(firstTargetEntity),
                    checkNotNull(firstEye),
                    checkNotNull(firstTarget),
                    checkNotNull(firstRig),
                )
            }
            fader.step(active, delta)
        }
        if (fader.size != lastFaderSize) {
            occluderSetDirty = true
            lastFaderSize = fader.size
        }
        applyFades(world)
    }

    @Suppress("LongParameterList") // Reuses cached hits when the single active third-person rig is stationary.
    private fun stepSingleCamera(
        world: World,
        cameraEntity: Entity,
        targetEntity: Entity,
        eye: Vec3f,
        target: Transform,
        rig: CameraRig,
    ) {
        if (castCache.tryReuse(cameraEntity, targetEntity, eye, target.position, rig.offsetPosition)) {
            val hits = castCache.hits
            for (i in hits.indices) {
                val owner = hits[i]
                if (world.isAlive(owner)) {
                    if (fader.opacityOf(owner) >= 1f) occluderSetDirty = true
                    fader.blocking(owner)
                }
            }
            return
        }
        castCache.begin(cameraEntity, targetEntity, eye, target.position, rig.offsetPosition)
        findOccluders(world, eye, target, rig, recordHits = true)
    }

    /** Whether [rig], on [camera], is the active third-person camera, the one whose view is faded clear. */
    private fun fades(world: World, camera: Entity, rig: CameraRig): Boolean =
        rig.mode == CameraMode.ThirdPerson && world.has(camera, ACTIVE_CAMERA)

    /** Reports every occluder on the rays from [eye] to [target]'s feet, chest and head. */
    private fun findOccluders(
        world: World,
        eye: Vec3f,
        target: Transform,
        rig: CameraRig,
        recordHits: Boolean = false,
    ) {
        val base = target.position
        for (share in TARGET_HEIGHTS) {
            point.set(rig.offsetPosition).scale(share).add(base)
            castThrough(world, eye, point, rig.targetEntity, recordHits)
        }
    }

    /** Casts from [from] to [to], reporting each static body passed through, up to [MAX_HITS_PER_RAY]. */
    private fun castThrough(world: World, from: Vec3f, to: Vec3f, target: Entity?, recordHits: Boolean) {
        origin.set(from)
        direction.set(to).sub(from)
        var remaining = sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z)
        if (remaining <= 0f) return
        direction.scale(1f / remaining)
        var hits = 0
        while (hits < MAX_HITS_PER_RAY && remaining > 0f) {
            val hit = physics.raycast(origin, direction, remaining, CollisionLayers.World) ?: break
            val owner = bodies.entityFor(hit.handle)
            if (isOccluderBody(world, owner, target)) {
                val blocking = requireNotNull(owner)
                if (fader.opacityOf(blocking) >= 1f) occluderSetDirty = true
                fader.blocking(blocking)
                if (recordHits && blocking !in castCache.hits) castCache.hits.add(blocking)
            }
            val step = hit.distance + STEP_PAST
            origin.set(direction).scale(step).add(origin)
            remaining -= step
            hits++
        }
    }

    private fun isOccluderBody(world: World, owner: Entity?, target: Entity?): Boolean =
        owner != null && owner != target && world.get<PhysicsBody>(owner)?.shape !is HeightFieldShape

    /** Writes each faded occluder's opacity on its meshes, and takes it off the meshes no longer faded. */
    private fun applyFades(world: World) {
        if (fader.size == 0 && fadedMeshes.isEmpty()) {
            if (cachedOccluderMeshes.isNotEmpty()) cachedOccluderMeshes.clear()
            occluderSetDirty = false
            meshesRefreshFrames = 0
            return
        }
        stillFaded.clear()
        if (fader.size > 0) {
            updateFadedMeshes(world)
        } else if (cachedOccluderMeshes.isNotEmpty()) {
            cachedOccluderMeshes.clear()
        }
        if (fadedMeshes.isNotEmpty()) {
            for (mesh in fadedMeshes) {
                if (mesh !in stillFaded && world.isAlive(mesh)) world.remove<DitherFade>(mesh)
            }
        }
        val previous = fadedMeshes
        fadedMeshes = stillFaded
        stillFaded = previous
    }

    private fun updateFadedMeshes(world: World) {
        if (occluderSetDirty || ++meshesRefreshFrames >= MESH_SCAN_REFRESH_FRAMES) {
            cachedOccluderMeshes.clear()
            world.queryEach(MESH_RENDERER) { mesh, _ ->
                if (fadeAbove(world, mesh) < 1f) cachedOccluderMeshes.add(mesh)
            }
            occluderSetDirty = false
            meshesRefreshFrames = 0
        }
        for (i in cachedOccluderMeshes.indices) {
            val mesh = cachedOccluderMeshes[i]
            if (!world.isAlive(mesh)) continue
            val opacity = fadeAbove(world, mesh)
            if (opacity < 1f) {
                stillFaded += mesh
                val existing = world.get<DitherFade>(mesh)
                if (existing == null) {
                    world.add(mesh, DitherFade(opacity))
                } else if (existing.opacity != opacity) {
                    existing.opacity = opacity
                }
            }
        }
    }

    /** The opacity of the faded occluder at or above [node], or `1` for none. */
    private fun fadeAbove(world: World, node: Entity): Float {
        var at: Entity? = node
        var steps = 0
        var opacity = 1f
        while (at != null && opacity >= 1f && steps++ < MAX_DEPTH) {
            opacity = fader.opacityOf(at)
            at = world.get<Transform>(at)?.parent
        }
        return opacity
    }

    private companion object {
        // The target's feet, chest and head, as shares of the rig's offset above it.
        val TARGET_HEIGHTS = floatArrayOf(0.1f, 0.6f, 1f)
        const val MAX_HITS_PER_RAY = 4

        // How far past a hit the next ray starts, so it does not find the same face again.
        const val STEP_PAST = 0.01f
        const val MAX_DEPTH = 64

        val CAMERA = Camera::class
        val CAMERA_RIG = CameraRig::class
        val ACTIVE_CAMERA = ActiveCamera::class
        val MESH_RENDERER = MeshRenderer::class
    }
}

private class OccluderCastCache {
    val hits = ArrayList<Entity>()
    private val lastEye = Vec3f()
    private val lastTargetPos = Vec3f()
    private val lastOffset = Vec3f()
    private var lastCamera: Entity? = null
    private var lastTarget: Entity? = null
    private var valid = false
    private var framesSinceCast = 0

    fun tryReuse(camera: Entity, target: Entity, eye: Vec3f, targetPos: Vec3f, offset: Vec3f): Boolean {
        val sameEntities = valid && camera == lastCamera && target == lastTarget
        val fresh = sameEntities && framesSinceCast < RAYCAST_REFRESH_FRAMES
        val samePose = fresh && within(eye, lastEye) && within(targetPos, lastTargetPos) && within(offset, lastOffset)
        if (samePose) framesSinceCast++
        return samePose
    }

    fun begin(camera: Entity, target: Entity, eye: Vec3f, targetPos: Vec3f, offset: Vec3f) {
        hits.clear()
        lastCamera = camera
        lastTarget = target
        lastEye.set(eye)
        lastTargetPos.set(targetPos)
        lastOffset.set(offset)
        valid = true
        framesSinceCast = 0
    }

    fun clear() {
        valid = false
        lastCamera = null
        lastTarget = null
        hits.clear()
        framesSinceCast = 0
    }

    private fun within(a: Vec3f, b: Vec3f): Boolean {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz <= RAYCAST_MOVE_EPSILON_SQ
    }
}

// Re-cast at least every 15 frames while stationary so newly spawned static bodies are still picked up.
private const val RAYCAST_REFRESH_FRAMES = 15

// Refresh cached descendant meshes while an occluder stays faded in case child meshes attach late.
private const val MESH_SCAN_REFRESH_FRAMES = 30
private const val RAYCAST_MOVE_EPSILON_SQ = 1e-6f
