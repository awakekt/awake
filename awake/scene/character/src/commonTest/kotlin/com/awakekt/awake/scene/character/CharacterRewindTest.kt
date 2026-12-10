/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.jolt.createJoltPhysicsWorld
import com.awakekt.awake.scene.binding.SceneComponentRegistry
import com.awakekt.awake.scene.binding.instantiate
import com.awakekt.awake.scene.controls.movement.MovementControl
import com.awakekt.awake.scene.controls.movement.registerControls
import com.awakekt.awake.scene.core.Name
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.document.SceneLoader
import com.awakekt.awake.scene.physics.PhysicsSystem
import com.awakekt.awake.scene.physics.registerPhysics
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [CharacterController.rewind] on Jolt: steps replayed from where an earlier step left the character
 * move it as they did the first time. After a [CharacterController.teleport] there, the first replayed
 * step would start off the ground and at rest, spending a jump and starting a rise over.
 */
class CharacterRewindTest {
    private val registry = SceneComponentRegistry().registerControls().registerPhysics().registerCharacter()

    @Test
    fun aJumpReplayedFromARewindOntoTheGroundRisesAsTheFirstOneDid() = runTest {
        val arena = arena()
        arena.run(SETTLE_STEPS)
        val stood = arena.position.copy()
        assertTrue(arena.character.isGrounded, "precondition: it stands")

        val first = arena.jumpFor(JUMP_STEPS)
        arena.character.rewind(arena.transform, stood, verticalVelocity = 0f)
        arena.character.jumpWasHeld = false
        val replayed = arena.jumpFor(JUMP_STEPS)

        assertTrue(first > stood.y + MIN_RISE, "the first jump rose: ${first - stood.y}")
        assertEquals(first, replayed, TOLERANCE, "the replayed jump rises as far in as many steps")
    }

    @Test
    fun aRiseReplayedFromARewindInTheAirFollowsTheSameArc() = runTest {
        val arena = arena()
        arena.run(SETTLE_STEPS)
        arena.jumpFor(1)
        arena.run(RISE_STEPS)
        val at = arena.position.copy()
        val speed = arena.character.verticalVelocity
        assertTrue(speed > 0f, "precondition: still rising, at $speed")
        arena.run(ARC_STEPS)
        val first = arena.position.y

        arena.character.rewind(arena.transform, at, speed)
        arena.run(ARC_STEPS)

        assertEquals(first, arena.position.y, TOLERANCE, "the replay follows the arc the first rise did")
    }

    private suspend fun arena(): Arena {
        val world = World()
        SceneLoader.decode(SCENE).instantiate(world = world, componentRegistry = registry)
        val physicsWorld = createJoltPhysicsWorld()
        var player: Entity? = null
        world.queryEach(Name::class) { entity, name -> if (name.value == "Player") player = entity }
        return Arena(world, PhysicsSystem(physicsWorld), CharacterControllerSystem(physicsWorld), player!!)
    }

    private class Arena(
        val world: World,
        val physics: PhysicsSystem,
        val characters: CharacterControllerSystem,
        val player: Entity,
    ) {
        val transform get() = world.get<Transform>(player)!!
        val position: Vec3f get() = transform.position
        val character get() = world.get<CharacterController>(player)!!
        private val intent get() = world.get<MovementControl>(player)!!

        fun run(steps: Int) = repeat(steps) {
            physics.update(world, DELTA)
            characters.update(world, DELTA)
        }

        /** Holds jump for [steps] steps, then lets go; the height it reached. */
        fun jumpFor(steps: Int): Float {
            intent.jump = true
            run(steps)
            intent.jump = false
            return position.y
        }
    }

    private companion object {
        const val DELTA = 1f / 60f
        const val SETTLE_STEPS = 120
        const val JUMP_STEPS = 10
        const val RISE_STEPS = 5
        const val ARC_STEPS = 20
        const val MIN_RISE = 0.3f
        const val TOLERANCE = 1e-4f

        const val SCENE = """
{ "version": 1, "name": "x", "nodes": [
  { "name": "Floor", "transform": { "position": { "x": 0.0, "y": -0.1, "z": 0.0 } }, "components": [
    { "component": "physics_body", "shape": { "type": "box", "halfExtents": { "x": 10.0, "y": 0.1, "z": 10.0 } } }
  ] },
  { "name": "Player", "transform": { "position": { "x": 0.0, "y": 3.0, "z": 0.0 } }, "components": [
    { "component": "movement_control", "speed": 4.0 },
    { "component": "character_controller", "jumpSpeed": 5.0 }
  ] }
] }
"""
    }
}
