/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.ComponentTypeId
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.EntityList
import com.awakekt.awake.ecs.InterpolatedSystem
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.scene.controls.movement.CameraRelativeBasis
import com.awakekt.awake.scene.controls.movement.MovementControl
import com.awakekt.awake.scene.core.motion.GroundContact
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.physics.character.KinematicCharacterController

/**
 * Moves every [CharacterController] entity through [physicsWorld]: its [MovementControl] intent,
 * relative to the active camera for a player and in world space for an agent, at the intent's speed or [defaultSpeed], plus gravity, a jump when
 * the intent asks while grounded, and whatever the ground under it is carrying. Walls stop it,
 * steps and slopes within its limits don't.
 *
 * Register it in the fixed phase, after `PhysicsSystem`, so it collides with bodies that step
 * built, and falls the same on every frame rate. A character whose [CharacterController.motionMode] is
 * [CharacterMotionMode.Free] is moved by its intent as a world velocity instead, with no gravity and
 * no ground, through the same collision. Between steps, [interpolate] shows each character
 * between its last two stepped poses, so a following camera and its walk move on every frame. Don't also run `MatrixRelativeMovementSystem`
 * on these entities: it moves them straight through walls.
 *
 * A walking character turns toward its intent by [MovementControl.turnSpeed]; a free one turns only when
 * game code sets [CharacterController.steppedYaw], which is recorded and blended between steps the same way,
 * or toward its intent's horizontal direction when [CharacterController.freeFacesIntent] is on. Pitch is
 * written only for a character game code pitches through [CharacterController.steppedPitch].
 *
 * @param physicsWorld The physics simulation world in which the character controller operates.
 * @param defaultSpeed Default horizontal locomotion speed in units per second when intent does not specify one.
 */
class CharacterControllerSystem(
    private val physicsWorld: PhysicsWorld,
    private val defaultSpeed: Float = DEFAULT_SPEED,
) : InterpolatedSystem {
    private val basis = CameraRelativeBasis()
    private val motion = Vec3f()

    // The world direction the last grounded step walked, for turning toward it.
    private var moveX = 0f
    private var moveZ = 0f

    // Each controller this system built, beside its character's entity, so the body a character
    // carries of its own (CharacterConfig.innerBody) is destroyed when the character goes. Left in
    // the physics world, it stands where the character was, solid, and still trips every sensor.
    // Lists rather than a map, so checking them each step allocates nothing.
    private val builtFor = EntityList()
    private val built = ArrayList<KinematicCharacterController>()

    /** The scene's terrain bodies, for lifting a character found under one. */
    private val terrains = SceneTerrainColliders()

    // Resolved once per world generation to avoid per-step KClass map lookups.
    private var typesWorld: World? = null
    private var typesGeneration = -1
    private var movementTypeId = ComponentTypeId(0)
    private var groundContactTypeId = ComponentTypeId(0)
    private var characterTypeId = ComponentTypeId(0)

    private fun resolveTypes(world: World) {
        if (typesWorld === world && typesGeneration == world.generation) return
        movementTypeId = world.typeId(MOVEMENT_CONTROL)
        groundContactTypeId = world.typeId(GROUND_CONTACT)
        characterTypeId = world.typeId(CHARACTER)
        typesWorld = world
        typesGeneration = world.generation
    }

    override fun update(world: World, delta: Float) {
        resolveTypes(world)
        basis.update(world)
        world.queryEach(TRANSFORM, CHARACTER) { entity, transform, character ->
            character.restoreSteppedYaw(transform)
            val body = character.controller
                ?: KinematicCharacterController(physicsWorld, character.config, transform.position)
                    .also { built ->
                        character.controller = built
                        track(entity, built)
                    }
            val intent = world.get<MovementControl>(entity, movementTypeId)
            if (character.motionMode == CharacterMotionMode.Free) {
                moveFree(character, body, intent, delta)
            } else {
                walk(character, body, intent, delta)
            }
            if (liftOutOfTerrain(world, body)) character.verticalVelocity = 0f
            transform.position.set(body.position)
            world.get<GroundContact>(entity, groundContactTypeId)?.let { contact ->
                val isFree = character.motionMode == CharacterMotionMode.Free
                contact.freeMotion = isFree
                contact.grounded = !isFree && character.isGrounded && character.verticalVelocity <= 0f
            }
            when {
                character.motionMode == CharacterMotionMode.Grounded -> intent?.turnToward(transform, moveX, moveZ, delta)
                character.freeFacesIntent && intent != null -> intent.turnToward(transform, intent.moveX, intent.moveZ, delta)
            }
            character.record(transform)
        }
        releaseGone(world)
    }

    /** One grounded step: the intent's direction at its speed, gravity or a jump, and the ground's motion. */
    private fun walk(
        character: CharacterController,
        body: KinematicCharacterController,
        intent: MovementControl?,
        delta: Float,
    ) {
        moveX = intent?.worldX(basis) ?: 0f
        moveZ = intent?.worldZ(basis) ?: 0f
        val step = (intent?.currentSpeed(defaultSpeed) ?: defaultSpeed) * delta

        // Just after take-off the ground probe still reaches the floor, so a rising character
        // is airborne whatever the probe says; otherwise the next step would cancel the jump.
        // Requiring a release between jumps prevents a held jump action from pogo-hopping on
        // touchdown, which kept GroundContact.grounded false and froze airborne locomotion clips. A
        // character that repeats a held jump hops again only after a whole step spent standing.
        val standing = body.isGrounded && character.verticalVelocity <= 0f
        val jumpWanted = intent?.jump == true
        val jumpPressed = jumpWanted && (!character.jumpWasHeld || character.hopsAgainWhileHeld)
        character.jumpWasHeld = jumpWanted
        character.wasStanding = standing
        character.verticalVelocity = when {
            standing && jumpPressed && character.jumpSpeed > 0f -> character.jumpSpeed
            standing -> 0f
            else -> character.verticalVelocity + character.gravity * delta
        }
        motion.set(
            moveX * step + body.groundVelocity.x * delta,
            character.verticalVelocity * delta + body.groundVelocity.y * delta,
            moveZ * step + body.groundVelocity.z * delta,
        )
        body.move(motion, delta)
    }

    /**
     * One free step: the intent's `moveX`, `moveY`, `moveZ` as a world velocity, its height held
     * within [CharacterController.freeMinY] and [CharacterController.freeMaxY].
     */
    private fun moveFree(
        character: CharacterController,
        body: KinematicCharacterController,
        intent: MovementControl?,
        delta: Float,
    ) {
        character.jumpWasHeld = intent?.jump == true
        character.wasStanding = false
        val y = body.position.y
        val wanted = y + (intent?.moveY ?: 0f) * delta
        val held = minOf(maxOf(wanted, character.freeMinY), character.freeMaxY)
        motion.set((intent?.moveX ?: 0f) * delta, held - y, (intent?.moveZ ?: 0f) * delta)
        body.moveFree(motion, delta)
    }

    /**
     * Puts [body] back on top of the scene's terrain if it ended up under it, and reports whether
     * it did (#1209). A heightfield is solid only from above, so nothing else brings it back. A
     * character standing on the terrain can't be under it, so it costs nothing; any other costs a
     * ray per terrain under it.
     */
    private fun liftOutOfTerrain(world: World, body: KinematicCharacterController): Boolean {
        val surfaces = terrains.of(world)
        if (surfaces.isEmpty() || terrains.isTerrain(body.groundBody)) return false
        var lifted = false
        for (index in surfaces.indices) {
            if (body.liftOutOf(surfaces[index])) {
                lifted = true
                break
            }
        }
        return lifted
    }

    /** Keeps [controller] as [entity]'s, disposing one built for it before: its component was replaced. */
    private fun track(entity: Entity, controller: KinematicCharacterController) {
        val index = builtFor.indexOf(entity)
        if (index < 0) {
            builtFor.add(entity)
            built += controller
        } else {
            built[index].dispose()
            built[index] = controller
        }
    }

    /** Disposes the controllers whose character was destroyed or lost its [CharacterController]. */
    private fun releaseGone(world: World) {
        var index = builtFor.size
        while (--index >= 0) {
            val entity = builtFor[index]
            if (world.isAlive(entity) && world.get<CharacterController>(entity, characterTypeId)?.controller === built[index]) continue
            built[index].dispose()
            builtFor.removeAt(index)
            built.removeAt(index)
        }
    }

    override fun interpolate(world: World, alpha: Float) {
        world.queryEach(TRANSFORM, CHARACTER) { _, transform, character -> character.blendInto(transform, alpha) }
    }

    private companion object {
        const val DEFAULT_SPEED = 5f

        // Hoisted: a `Type::class` literal builds a new KClass each time it runs, and interpolate runs every frame.
        val TRANSFORM = Transform::class
        val CHARACTER = CharacterController::class
        val MOVEMENT_CONTROL = MovementControl::class
        val GROUND_CONTACT = GroundContact::class
    }
}
