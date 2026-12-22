/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.ecs.World
import com.awakekt.awake.physics.BoxShape
import com.awakekt.awake.physics.CapsuleShape
import com.awakekt.awake.physics.MotionType
import com.awakekt.awake.physics.PhysicsWorld
import com.awakekt.awake.physics.jolt.createJoltPhysicsWorld
import com.awakekt.awake.scene.controls.movement.MovementControl
import com.awakekt.awake.scene.core.motion.GroundContact
import com.awakekt.awake.scene.core.transform.Transform
import com.awakekt.awake.scene.physics.PhysicsBody
import com.awakekt.awake.scene.physics.PhysicsSystem
import com.awakekt.awake.scene.physics.character.CharacterConfig
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SwimLocomotionTest {
    @Test
    fun surfaceBuoyancyFloatsTowardEquilibriumAndDampsIdleVelocity() {
        val state = SwimState()
        val waterY = 10f
        var feetY = waterY - 1.40f

        repeat(90) {
            SwimMotion.step(state, feetY = feetY, waterY = waterY, delta = DT)
            feetY += state.vy * DT
        }

        val expectedFeetY = waterY - SwimProfile.DEFAULT_FLOAT_FEET_DEPTH
        assertEquals(expectedFeetY, feetY, 0.05f)
        assertEquals(SwimPhase.Float, state.phase)
        assertFalse(state.underwater)
        assertTrue(abs(state.vx) < 0.01f && abs(state.vz) < 0.01f)
    }

    @Test
    fun horizontalSurfaceSwimTransitionsPhaseAndUsesSurfaceFeetDepth() {
        val state = SwimState()
        state.moveForward = 1f
        val waterY = 10f
        var feetY = waterY - SwimProfile.DEFAULT_FLOAT_FEET_DEPTH

        repeat(90) {
            SwimMotion.step(state, feetY = feetY, waterY = waterY, delta = DT)
            feetY += state.vy * DT
        }

        assertEquals(SwimPhase.SurfaceSwim, state.phase)
        assertEquals(-SwimProfile.DEFAULT_SWIM_SPEED, state.vz, 0.1f)
        assertEquals(waterY - SwimProfile.DEFAULT_SURFACE_SWIM_FEET_DEPTH, feetY, 0.05f)
    }

    @Test
    fun underwaterHeadSubmergeAndExitUseHysteresis() {
        val state = SwimState()
        val waterY = 10f

        // Above headSubmergeDepth (1.48m): not yet underwater.
        SwimMotion.step(state, feetY = waterY - 1.42f, waterY = waterY, delta = DT)
        assertFalse(state.underwater)

        // Crossing headSubmergeDepth enters underwater.
        SwimMotion.step(state, feetY = waterY - 1.55f, waterY = waterY, delta = DT)
        assertTrue(state.underwater)
        assertEquals(SwimPhase.Underwater, state.phase)

        // Rising into the hysteresis band (between 1.34m and 1.48m) stays underwater.
        SwimMotion.step(state, feetY = waterY - 1.40f, waterY = waterY, delta = DT)
        assertTrue(state.underwater)

        // Clearing headExitDepth (1.34m) leaves underwater.
        SwimMotion.step(state, feetY = waterY - 1.28f, waterY = waterY, delta = DT)
        assertFalse(state.underwater)
    }

    @Test
    fun diveAndAscendControlsAndCameraPitchSteerVertically() {
        val state = SwimState()
        val waterY = 10f
        var feetY = waterY - SwimProfile.DEFAULT_FLOAT_FEET_DEPTH

        // Steep downward camera pitch while swimming forward dives underwater.
        state.moveForward = 1f
        state.cameraPitch = -0.85f
        repeat(60) {
            SwimMotion.step(state, feetY = feetY, waterY = waterY, delta = DT)
            feetY += state.vy * DT
        }
        assertTrue(state.underwater)
        assertTrue(state.vy < -0.5f)
        assertTrue(state.bodyPitch < 0f, "diving underwater pitches nose down")

        // Holding ascend climbs back up.
        state.moveForward = 0f
        state.ascendHeld = true
        repeat(45) {
            SwimMotion.step(state, feetY = feetY, waterY = waterY, delta = DT)
            feetY += state.vy * DT
        }
        assertTrue(state.vy > 0.5f)
    }

    @Test
    fun keyedWorldIntentMatchesLocalCameraRelativeSimulation() {
        val local = SwimState().apply {
            forwardX = 0.6f
            forwardZ = -0.8f
            rightX = 0.8f
            rightZ = 0.6f
            moveForward = 1f
            moveX = 0.5f
            cameraPitch = -0.75f
            runMode = false
        }
        SwimMotion.updateKeyedIntent(local)

        val remote = SwimState().apply {
            worldControlled = true
            worldMoveX = local.keyedWorldX
            worldMoveZ = local.keyedWorldZ
            ascendHeld = local.keyedAscend
            diveIntent = local.keyedDive
            runMode = local.keyedRun
        }
        assertTrue(local.keyedDive)
        assertFalse(local.keyedAscend)
        assertFalse(local.keyedRun)

        SwimMotion.step(local, feetY = 8.5f, waterY = 10f, delta = DT)
        SwimMotion.step(remote, feetY = 8.5f, waterY = 10f, delta = DT)

        assertEquals(local.vx, remote.vx, 0.001f)
        assertEquals(local.vz, remote.vz, 0.001f)
    }

    @Test
    fun stepWithDirectionSteersWorldVectorWithCustomProfile() {
        val profile = SwimProfile(
            enterDepth = 1.6f,
            exitDepth = 1.3f,
            floatFeetDepth = 1.5f,
            surfaceSwimFeetDepth = 1.35f,
            headSubmergeDepth = 2.0f,
            headExitDepth = 1.8f,
            swimSpeed = 5.0f,
        )
        val state = SwimState()
        repeat(60) {
            SwimMotion.stepWithDirection(
                state = state,
                feetY = 8.65f,
                waterY = 10f,
                delta = DT,
                dirX = 1f,
                dirZ = 0f,
                profile = profile,
            )
        }
        assertEquals(5.0f, state.vx, 0.1f)
        assertEquals(0f, state.vz, 0.05f)
        assertEquals(SwimPhase.SurfaceSwim, state.phase)
        assertEquals(
            10f - profile.surfaceSwimFeetDepth + 0.9f,
            SwimMotion.maxCenterY(waterY = 10f, feetBelow = 0.9f, ascending = false, profile = profile),
            0.001f,
        )
    }

    @Test
    fun shoreClimbAssistLiftsForLowDockAndRejectsTallCanalWall() = runTest {
        val rig = createShoreRig()
        try {
            val rayOrigin = Vec3f()
            val baseMaxY = SwimMotion.maxCenterY(SHORE_WATER_Y, SHORE_FEET_OFFSET, ascending = false)

            val dockSwim = SwimState(waterY = SHORE_WATER_Y, waterDepth = 1.1f).apply { vx = 2.5f }
            val dockMaxY = SwimShore.applyClimbAssist(
                controller = rig.controller,
                position = rig.transform.position,
                state = dockSwim,
                feetOffset = SHORE_FEET_OFFSET,
                surfaceY = SHORE_WATER_Y,
                physics = rig.physics,
                rayOrigin = rayOrigin,
            )
            assertTrue(dockMaxY > baseMaxY, "low dock lip should raise freeMaxY")
            assertTrue(dockSwim.vy > 0.5f, "low dock lip should boost upward climb velocity")

            val wallSwim = SwimState(waterY = SHORE_WATER_Y, waterDepth = 1.1f).apply { vx = -2.5f }
            val wallMaxY = SwimShore.applyClimbAssist(
                controller = rig.controller,
                position = rig.transform.position,
                state = wallSwim,
                feetOffset = SHORE_FEET_OFFSET,
                surfaceY = SHORE_WATER_Y,
                physics = rig.physics,
                rayOrigin = rayOrigin,
            )
            assertEquals(baseMaxY, wallMaxY, 0.001f)
            assertEquals(0f, wallSwim.vy, 0.001f)

            val divingSwim = SwimState(waterY = SHORE_WATER_Y, waterDepth = 1.1f).apply {
                vx = 2.5f
                diveHeld = true
            }
            val divingMaxY = SwimShore.applyClimbAssist(
                controller = rig.controller,
                position = rig.transform.position,
                state = divingSwim,
                feetOffset = SHORE_FEET_OFFSET,
                surfaceY = SHORE_WATER_Y,
                physics = rig.physics,
                rayOrigin = rayOrigin,
            )
            assertEquals(baseMaxY, divingMaxY, 0.001f)
        } finally {
            rig.physics.destroy()
        }
    }

    @Test
    fun shouldExitWaterDetectsDrySurfaceAndShallowGround() = runTest {
        val rig = createShoreRig()
        try {
            assertTrue(SwimShore.shouldExitWater(Float.NaN, feetY = 4f, rig.transform.position, rig.controller))
            assertFalse(
                SwimShore.shouldExitWater(
                    surfaceY = SHORE_WATER_Y,
                    feetY = SHORE_WATER_Y - 1.2f,
                    position = rig.transform.position,
                    controller = rig.controller,
                    groundHeight = { _, _ -> SHORE_WATER_Y - 1.5f },
                ),
            )
            assertTrue(
                SwimShore.shouldExitWater(
                    surfaceY = SHORE_WATER_Y,
                    feetY = SHORE_WATER_Y - 0.7f,
                    position = rig.transform.position,
                    controller = rig.controller,
                    groundHeight = { _, _ -> SHORE_WATER_Y - 0.8f },
                ),
            )
        } finally {
            rig.physics.destroy()
        }
    }

    private suspend fun createShoreRig(): ShoreRig {
        val physics = createJoltPhysicsWorld()
        val world = World()
        val physicsSystem = PhysicsSystem(physics)
        val charSystem = CharacterControllerSystem(physics)

        // Low dock ledge at +X (top surface at SHORE_WATER_Y + 0.20m -> climbable).
        val dock = world.create()
        world.add(dock, Transform(position = Vec3f(1.5f, SHORE_WATER_Y - 0.80f, 0f)))
        world.add(dock, PhysicsBody(shape = BoxShape(Vec3f(1.0f, 1.0f, 2.0f)), motionType = MotionType.STATIC))

        // Tall vertical masonry wall at -X (top surface at SHORE_WATER_Y + 1.50m -> rejected).
        val wall = world.create()
        world.add(wall, Transform(position = Vec3f(-1.5f, SHORE_WATER_Y, 0f)))
        world.add(wall, PhysicsBody(shape = BoxShape(Vec3f(1.0f, 1.5f, 2.0f)), motionType = MotionType.STATIC))

        val entity = world.create()
        val transform = Transform(position = Vec3f(0f, SHORE_WATER_Y - 1.1f + SHORE_FEET_OFFSET, 0f))
        val controller = CharacterController(
            config = CharacterConfig(CapsuleShape(0.35f, 0.55f)),
            gravity = -20f,
            jumpSpeed = 6f,
        )
        controller.motionMode = CharacterMotionMode.Free
        world.add(entity, transform)
        world.add(entity, controller)
        world.add(entity, MovementControl())
        world.add(entity, GroundContact())
        physicsSystem.update(world, DT)
        charSystem.update(world, DT)

        return ShoreRig(physics, transform, controller)
    }

    private class ShoreRig(
        val physics: PhysicsWorld,
        val transform: Transform,
        val controller: CharacterController,
    )

    private companion object {
        const val DT = 1f / 60f
        const val SHORE_WATER_Y = 5.0f
        const val SHORE_FEET_OFFSET = 0.9f
    }
}
