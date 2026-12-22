/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.CapsuleShape
import com.awakekt.awake.physics.MeshShape
import com.awakekt.awake.physics.MotionType
import com.awakekt.awake.physics.jolt.createJoltPhysicsWorld
import com.awakekt.awake.scene.controls.movement.MovementControl
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.physics.PhysicsBody
import com.awakekt.awake.scene.physics.PhysicsSystem
import com.awakekt.awake.scene.physics.character.CharacterConfig
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EnclosedMeshEscapeTest {

    @Test
    fun detectsAndEscapesCharacterTrappedInsideOutwardFacingClosedMesh() = runTest {
        val world = World()
        val physicsWorld = createJoltPhysicsWorld()
        try {
            val boxEntity = world.create()
            world.add(boxEntity, Transform(position = Vec3f(0f, 0f, 0f)))
            world.add(boxEntity, PhysicsBody(shape = closedBoxMesh(outward = true), motionType = MotionType.STATIC))

            val player = world.create()
            val transform = Transform(position = Vec3f(0f, 1.0f, 0f))
            val controller = CharacterController(CharacterConfig(CapsuleShape(0.4f, 0.4f)), jumpSpeed = 0f, gravity = 0f)
            world.add(player, transform)
            world.add(player, controller)

            val physics = PhysicsSystem(physicsWorld)
            val characters = CharacterControllerSystem(physicsWorld)
            physics.update(world, DELTA)
            characters.update(world, DELTA)

            val probe = EnclosedMeshProbe()
            assertTrue(probe.isEnclosed(physicsWorld, controller, transform.position), "character inside outward box must be detected as enclosed")

            val escape = EnclosedMeshEscape(stuckSeconds = 0.2f, movedMetres = 0.25f)
            assertFalse(escape.step(player.packed, controller, transform, physicsWorld, 0.1f))
            assertTrue(escape.step(player.packed, controller, transform, physicsWorld, 0.15f), "stalled trapped character must be rescued")
            assertFalse(probe.isEnclosed(physicsWorld, controller, transform.position), "rescued position must be outside enclosing mesh")
            assertTrue(transform.position.y > 3.0f, "expected escape onto roof (y > 3), got ${transform.position}")
        } finally {
            physicsWorld.destroy()
        }
    }

    @Test
    fun doesNotFlagNormalInwardFacingInteriorRoom() = runTest {
        val world = World()
        val physicsWorld = createJoltPhysicsWorld()
        try {
            val roomEntity = world.create()
            world.add(roomEntity, Transform(position = Vec3f(0f, 0f, 0f)))
            world.add(roomEntity, PhysicsBody(shape = closedBoxMesh(outward = false), motionType = MotionType.STATIC))

            val player = world.create()
            val transform = Transform(position = Vec3f(0f, 1.0f, 0f))
            val controller = CharacterController(CharacterConfig(CapsuleShape(0.4f, 0.4f)), jumpSpeed = 0f, gravity = 0f)
            world.add(player, transform)
            world.add(player, controller)

            val physics = PhysicsSystem(physicsWorld)
            val characters = CharacterControllerSystem(physicsWorld)
            physics.update(world, DELTA)
            characters.update(world, DELTA)

            val probe = EnclosedMeshProbe()
            assertFalse(probe.isEnclosed(physicsWorld, controller, transform.position), "front-facing room must never be flagged as enclosed")

            val escape = EnclosedMeshEscape(stuckSeconds = 0.1f)
            assertFalse(escape.step(player.packed, controller, transform, physicsWorld, 0.2f))
        } finally {
            physicsWorld.destroy()
        }
    }

    @Test
    fun movementIntentAndValidationRulesWorkCleanly() {
        val control = MovementControl()
        assertFalse(control.hasMovementIntent())
        control.moveX = 0.5f
        assertTrue(control.hasMovementIntent())
        control.moveX = 0f
        control.jump = true
        assertTrue(control.hasMovementIntent())

        assertFailsWith<IllegalArgumentException> { EnclosedMeshEscape(stuckSeconds = 0f) }
        assertFailsWith<IllegalArgumentException> { EnclosedMeshEscape(movedMetres = -1f) }
        assertFailsWith<IllegalArgumentException> { EnclosedMeshEscape(probeCooldownSeconds = -0.1f) }
        assertFailsWith<IllegalArgumentException> { EnclosedMeshEscape(postEscapeCooldownSeconds = -0.1f) }
    }

    private fun closedBoxMesh(outward: Boolean): MeshShape {
        val vertices = floatArrayOf(
            -2f, 0f, -2f, // 0
            2f, 0f, -2f, // 1
            2f, 0f, 2f, // 2
            -2f, 0f, 2f, // 3
            -2f, 3f, -2f, // 4
            2f, 3f, -2f, // 5
            2f, 3f, 2f, // 6
            -2f, 3f, 2f, // 7
        )
        val outwardIndices = intArrayOf(
            2, 1, 5, 2, 5, 6, // +X
            0, 3, 7, 0, 7, 4, // -X
            3, 2, 6, 3, 6, 7, // +Z
            1, 0, 4, 1, 4, 5, // -Z
            7, 6, 5, 7, 5, 4, // +Y
            0, 1, 2, 0, 2, 3, // -Y
        )
        val indices = if (outward) {
            outwardIndices
        } else {
            IntArray(outwardIndices.size) { i ->
                when (i % 3) {
                    1 -> outwardIndices[i + 1]
                    2 -> outwardIndices[i - 1]
                    else -> outwardIndices[i]
                }
            }
        }
        return MeshShape(vertices, indices)
    }

    private companion object {
        const val DELTA = 1f / 60f
    }
}
