/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.particles

import com.awakekt.awake.core.math.Frustum
import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.core.particles.ParticleSimulation
import com.awakekt.awake.ecs.World
import com.awakekt.awake.render.command.NO_MASK_LAYER
import com.awakekt.awake.render.passes.RenderDrawCommand
import com.awakekt.awake.render.passes.uniforms.ParticleExtraFields
import com.awakekt.awake.render.passes.uniforms.ParticleExtraUniformLayout
import com.awakekt.awake.render.passes.uniforms.setParticleInstance
import com.awakekt.awake.render.pipeline.AlphaMode
import com.awakekt.awake.render.pipeline.CullMode
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Converts live particle emitters into backend-neutral instanced draw packets: it culls each
 * emitter's particles against a view's frustum, sorts them back to front, and packs their positions,
 * sizes, colours and sprite frames the way the particle shader reads them.
 *
 * It takes the view as a [Lens] and finds where an entity is through an [EmitterPlacement], so it
 * works for any camera and any way of placing entities. `awake:scene:rendering` calls it with the
 * scene's camera; an app without a scene calls it with its own.
 */
class ParticleDrawBuilder {
    /** The current emitter entity's quad axes for [ParticleFacing.Flat], laid out like the camera basis. */
    private val planeBasis = FloatArray(PLANE_BASIS_FLOATS)

    /** The current emitter entity's quad axes for [ParticleFacing.Upright]: its +X and +Y. */
    private val uprightBasis = FloatArray(PLANE_BASIS_FLOATS)
    private val cameraBasis = FloatArray(PLANE_BASIS_FLOATS)

    /** The current emitter entity's frame, loaded only when one of its emitters is [ParticleSpace.Local]. */
    private val entityFrame = EmitterFrame()

    /** What a [ParticleSpace.World] pool is drawn through: mapping through it leaves every value exact. */
    private val worldFrame = EmitterFrame()
    private val placedPosition = Vec3f(0f, 0f, 0f)
    private val placedStretch = Vec3f(0f, 0f, 0f)
    private val frustumPlanes = FloatArray(Frustum.PLANE_ARRAY_SIZE)
    private val commandPool = ArrayList<RenderDrawCommand>()
    private var commandCursor = 0

    /**
     * Appends one draw packet to [destination] for every emitter in [world] that has live particles in
     * the view [lens] defines, [aspect] wide per unit of height; the emitters' children are drawn too.
     * The particles are culled with that view's frustum, so pass the aspect of the view being drawn.
     *
     * A [ParticleFacing.Flat] emitter draws along the plane of its entity's [placement] orientation
     * (its +X is the quads' right and its -Z their up, so a flat quad faces its +Y), or along the
     * world's ground when [placement] has none. A [ParticleFacing.Upright] emitter draws along its
     * entity's XY plane (its +X the quads' right and its +Y their up, so an upright quad faces its +Z),
     * or along the world's XY plane when [placement] has none. A [ParticleSpace.Local] emitter's
     * particles are drawn through its entity's frame as [placement] reports it now, so they move, turn
     * and scale with it.
     */
    fun appendWorldDrawCalls(
        destination: MutableList<RenderDrawCommand>,
        world: World,
        placement: EmitterPlacement,
        lens: Lens,
        aspect: Float,
    ) = appendWorldDrawCalls(destination, world, placement, lens, aspect, maxDrawDistance = 0f)

    /**
     * [appendWorldDrawCalls] with an optional world-space [maxDrawDistance] cutoff (`<= 0` disables
     * distance culling beyond the camera frustum). Allocates nothing on steady frames.
     */
    @Suppress("LongParameterList")
    fun appendWorldDrawCalls(
        destination: MutableList<RenderDrawCommand>,
        world: World,
        placement: EmitterPlacement,
        lens: Lens,
        aspect: Float,
        maxDrawDistance: Float,
    ) {
        val family = world.family<ParticleEmitter>()
        if (family.size == 0) return
        commandCursor = 0
        writeCameraBasis(lens)
        val planeCount = Frustum.writePlanes(lens, aspect, frustumPlanes)
        val effectiveMaxDist = if (maxDrawDistance > 0f && maxDrawDistance.isFinite()) maxDrawDistance else 0f
        family.forEach { entity, emitter ->
            if (!hasAnyLiveParticles(emitter)) return@forEach
            writeEntityBases(placement.orientation(world, entity))
            if (emitter.keepsAnyLocal()) entityFrame.load(placement, world, entity) else entityFrame.setIdentity()
            appendDrawCalls(destination, emitter, cameraBasis, planeCount, lens.eye, effectiveMaxDist)
        }
    }

    private fun hasAnyLiveParticles(emitter: ParticleEmitter): Boolean {
        var found = emitter.simulation.liveParticleCount > 0
        var i = 0
        val children = emitter.children
        while (!found && i < children.size) {
            found = hasAnyLiveParticles(children[i])
            i += 1
        }
        return found
    }

    private fun writeCameraBasis(lens: Lens) {
        val fdx = lens.center.x - lens.eye.x
        val fdy = lens.center.y - lens.eye.y
        val fdz = lens.center.z - lens.eye.z
        val fLen = sqrt(fdx * fdx + fdy * fdy + fdz * fdz)
        val invF = if (fLen > 0f) 1f / fLen else 0f
        val fx = fdx * invF
        val fy = fdy * invF
        val fz = fdz * invF

        val rdx = fy * lens.up.z - fz * lens.up.y
        val rdy = fz * lens.up.x - fx * lens.up.z
        val rdz = fx * lens.up.y - fy * lens.up.x
        val rLen = sqrt(rdx * rdx + rdy * rdy + rdz * rdz)
        val invR = if (rLen > 0f) 1f / rLen else 0f
        val rx = rdx * invR
        val ry = rdy * invR
        val rz = rdz * invR

        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx

        cameraBasis[0] = rx
        cameraBasis[1] = ry
        cameraBasis[2] = rz
        cameraBasis[3] = 0f
        cameraBasis[PLANE_UP_OFFSET] = ux
        cameraBasis[PLANE_UP_OFFSET + 1] = uy
        cameraBasis[PLANE_UP_OFFSET + 2] = uz
        cameraBasis[PLANE_UP_OFFSET + 3] = 0f
    }

    /** Builds and adds [emitter]'s own particle `RenderDrawCommand` (skipped if it has no live particles),
     * then recurses into every [ParticleEmitter.children] entry -- children have no `Entity` of
     * their own, so they're not reachable via `world.family<ParticleEmitter>()` and must be
     * walked here explicitly, same recursion shape [ParticleSystem] already uses to
     * advance them. [cameraBasis] is shared across the whole tree (computed once per frame by the
     * caller), not recomputed per emitter; a [ParticleFacing.Flat] emitter draws along [planeBasis],
     * its entity's plane, and a [ParticleFacing.Upright] one along [uprightBasis], its entity's XY plane;
     * the caller writes both first. */
    @Suppress("LongParameterList", "LongMethod")
    private fun appendDrawCalls(
        destination: MutableList<RenderDrawCommand>,
        emitter: ParticleEmitter,
        cameraBasis: FloatArray,
        planeCount: Int,
        eye: Vec3,
        maxDrawDistance: Float,
    ) {
        val frame = if (emitter.motion.space == ParticleSpace.Local) emitter.frame.apply { copyFrom(entityFrame) } else worldFrame
        val sim = emitter.simulation
        if (sim.liveParticleCount > 0) {
            emitter.syncToSimulation()
            val visibleCount = collectVisibleParticles(sim, frame, emitter.depthOrder, planeCount, eye, maxDrawDistance)
            emitter.depthOrder.sortFarToNear(visibleCount)
            buildVisibleInstances(emitter, sim, frame, visibleCount)
            if (emitter.instanceModelsBuffer.isNotEmpty()) {
                val visual = emitter.visual
                val uniformFloats = emitter.uniformFloatsBuffer
                quadBasis(visual.facing, cameraBasis).copyInto(
                    uniformFloats,
                    destinationOffset = ParticleExtraUniformLayout.offsetOf(ParticleExtraFields.CameraRight),
                )
                ParticleExtraUniformLayout.writeVec4(
                    destination = uniformFloats,
                    field = ParticleExtraFields.FrameInfo,
                    x = visual.frameCount.toFloat(),
                    y = if (visual.additive) 1f else 0f,
                    z = 0f,
                    w = 0f,
                )
                destination.add(
                    obtainParticleCommand(
                        emitter = emitter,
                        instanceModels = emitter.instanceModelsBuffer,
                        instanceColors = emitter.instanceColorsBuffer,
                        instanceFrames = emitter.instanceFramesBuffer,
                        uniformFloats = uniformFloats,
                        additive = visual.additive,
                    ),
                )
            }
        }
        for (i in emitter.children.indices) {
            appendDrawCalls(destination, emitter.children[i], cameraBasis, planeCount, eye, maxDrawDistance)
        }
    }

    @Suppress("LongParameterList")
    private fun collectVisibleParticles(
        sim: ParticleSimulation,
        frame: EmitterFrame,
        depthOrder: ParticleDepthOrder,
        planeCount: Int,
        eye: Vec3,
        maxDrawDistance: Float,
    ): Int {
        val sizeScale = frame.sizeScale
        val placed = placedPosition
        val visibleIndices = depthOrder.indices
        val visibleDistances = depthOrder.distances
        val hasMaxDist = maxDrawDistance > 0f
        var visibleCount = 0
        for (slot in 0 until sim.maxParticles) {
            if (!sim.isAlive(slot)) continue
            frame.toWorld(sim.posX[slot], sim.posY[slot], sim.posZ[slot], placed)
            val radius = abs(sim.scaleAt(slot)) * sizeScale
            val dx = placed.x - eye.x
            val dy = placed.y - eye.y
            val dz = placed.z - eye.z
            val distSq = dx * dx + dy * dy + dz * dz
            val inRange = !hasMaxDist || distSq <= (maxDrawDistance + radius) * (maxDrawDistance + radius)
            if (inRange && Frustum.containsSphere(frustumPlanes, planeCount, placed.x, placed.y, placed.z, radius)) {
                visibleIndices[visibleCount] = slot
                visibleDistances[visibleCount] = distSq
                visibleCount += 1
            }
        }
        return visibleCount
    }

    private fun buildVisibleInstances(
        emitter: ParticleEmitter,
        sim: ParticleSimulation,
        frame: EmitterFrame,
        visibleCount: Int,
    ) {
        val visibleIndices = emitter.depthOrder.indices
        val instanceModels = emitter.instanceModelsBuffer
        val instanceColors = emitter.instanceColorsBuffer
        val instanceFrames = emitter.instanceFramesBuffer
        instanceModels.clear()
        instanceColors.clear()
        instanceFrames.clear()
        val sizeScale = frame.sizeScale
        val placed = placedPosition
        val streak = placedStretch
        val visual = emitter.visual
        val stretch = if (visual.stretchWithVelocity) visual.stretchFactor else 0f
        for (index in 0 until visibleCount) {
            val slot = visibleIndices[index]
            while (emitter.modelPool.size <= index) emitter.modelPool += Mat4()
            while (emitter.colorPool.size <= index) emitter.colorPool += Vec4()
            frame.toWorld(sim.posX[slot], sim.posY[slot], sim.posZ[slot], placed)
            frame.toWorld(sim.velX[slot] * stretch, sim.velY[slot] * stretch, sim.velZ[slot] * stretch, streak, point = false)
            val model = emitter.modelPool[index].setParticleInstance(
                placed.x,
                placed.y,
                placed.z,
                sim.scaleAt(slot) * sizeScale,
                streak.x,
                streak.y,
                streak.z,
                rotation = if (visual.stretchWithVelocity) 0f else sim.rotation[slot],
            )
            instanceModels += model
            instanceColors += emitter.writeInstanceColor(slot, emitter.colorPool[index])
            instanceFrames += sim.frameAt(slot).toFloat()
        }
    }

    @Suppress("LongParameterList")
    private fun obtainParticleCommand(
        emitter: ParticleEmitter,
        instanceModels: List<Mat4>,
        instanceColors: List<Vec4>,
        instanceFrames: List<Float>,
        uniformFloats: FloatArray,
        additive: Boolean,
    ): RenderDrawCommand {
        val midModel = instanceModels[instanceModels.size / 2]
        if (commandCursor == commandPool.size) {
            val created = RenderDrawCommand(
                mesh = emitter.mesh,
                material = emitter.material,
                instanceModels = instanceModels,
                instanceColors = instanceColors,
                instanceFrames = instanceFrames,
                extraUniformFloats = uniformFloats,
                model = midModel,
                transparent = true,
                additive = additive,
            )
            commandPool += created
            commandCursor += 1
            return created
        }
        return commandPool[commandCursor++].set(
            mesh = emitter.mesh,
            material = emitter.material,
            model = midModel,
            extraUniformFloats = uniformFloats,
            vertexAnimation = NO_PARTICLE_VERTEX_ANIM,
            timeSeconds = 0f,
            instanceModels = instanceModels,
            instanceJointPalettes = null,
            instanceColors = instanceColors,
            instanceFrames = instanceFrames,
            cullMode = CullMode.None,
            alphaMode = AlphaMode.Opaque,
            alphaCutoff = 0.5f,
            transparent = true,
            shadowsOnly = false,
            worldBounds = null,
            additive = additive,
            sortOrder = 0,
            maskLayer = NO_MASK_LAYER,
            sortLayer = 0,
            castsShadows = true,
            exemptFromCoverings = false,
        )
    }

    /** The quad axes a [facing] emitter draws along: the camera's, or its entity's plane. */
    private fun quadBasis(facing: ParticleFacing, cameraBasis: FloatArray): FloatArray = when (facing) {
        ParticleFacing.Camera -> cameraBasis
        ParticleFacing.Flat -> planeBasis
        ParticleFacing.Upright -> uprightBasis
    }

    /**
     * [placed]'s +X as the quad's right in both bases; its -Z as a flat quad's up, so a flat quad faces
     * its +Y, and its +Y as an upright quad's up, so an upright quad faces its +Z. The world's axes
     * without one.
     */
    private fun writeEntityBases(placed: Mat4?) {
        val rightX = placed?.m00 ?: 1f
        val rightY = placed?.m10 ?: 0f
        val rightZ = placed?.m20 ?: 0f
        planeBasis.writeAxis(0, rightX, rightY, rightZ)
        planeBasis.writeAxis(PLANE_UP_OFFSET, -(placed?.m02 ?: 0f), -(placed?.m12 ?: 0f), -(placed?.m22 ?: 1f))
        uprightBasis.writeAxis(0, rightX, rightY, rightZ)
        uprightBasis.writeAxis(PLANE_UP_OFFSET, placed?.m01 ?: 0f, placed?.m11 ?: 1f, placed?.m21 ?: 0f)
    }

    private fun FloatArray.writeAxis(offset: Int, x: Float, y: Float, z: Float) {
        val length = sqrt(x * x + y * y + z * z).takeIf { it > 0f } ?: 1f
        this[offset] = x / length
        this[offset + 1] = y / length
        this[offset + 2] = z / length
        this[offset + 3] = 0f
    }
}

private const val PLANE_UP_OFFSET = 4
private const val PLANE_BASIS_FLOATS = 8
private val NO_PARTICLE_VERTEX_ANIM = Vec3f(0f, 0f, 0f)
