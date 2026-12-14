/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

class SpringBoneSolverTest {

    @Test
    fun windForceDeflectsChainAndStiffnessRecoversTowardRest() {
        val skeleton = buildHangingHairSkeleton()
        val pose = AnimationPose(skeleton)
        val solver = SpringBoneSolver(
            skeleton = skeleton,
            chain = listOf(1, 2, 3),
            config = SpringChainConfig(stiffness = 14f, drag = 0.2f, gravityY = -9.81f),
        )
        solver.reset(pose)

        // Apply sustained wind along +X.
        repeat(30) {
            solver.step(pose, deltaSeconds = 1f / 60f, externalForceX = 25f)
        }
        val tipAfterWind = computeBoneWorldPos(skeleton, pose, 3)
        assertTrue(tipAfterWind.x > 0.05f, "Wind should deflect hair tip toward +X (got x=${tipAfterWind.x})")

        // Stop wind and allow stiffness + gravity to return tip near rest X ~= 0.
        repeat(90) {
            solver.step(pose, deltaSeconds = 1f / 60f)
        }
        val tipAfterSettle = computeBoneWorldPos(skeleton, pose, 3)
        assertTrue(
            abs(tipAfterSettle.x) < abs(tipAfterWind.x) * 0.4f,
            "Hair tip should settle back toward rest (wind=${tipAfterWind.x}, settled=${tipAfterSettle.x})",
        )
    }

    @Test
    fun sphereColliderPreventsStrandFromEnteringHead() {
        val skeleton = buildHangingHairSkeleton()
        val pose = AnimationPose(skeleton)
        val sphereRadius = 0.25f
        val hitRadius = 0.02f
        val solver = SpringBoneSolver(
            skeleton = skeleton,
            chain = listOf(1, 2, 3),
            config = SpringChainConfig(stiffness = 4f, drag = 0.15f, gravityY = -9.81f, hitRadius = hitRadius),
            colliders = listOf(
                SpringCollider.Sphere(boneIndex = 0, offsetX = 0f, offsetY = -0.25f, offsetZ = 0f, radius = sphereRadius),
            ),
        )
        solver.reset(pose)

        // Push strand directly toward the head collider center at world (0, 1.35, 0).
        repeat(45) {
            solver.step(pose, deltaSeconds = 1f / 60f, externalForceZ = 20f)
        }
        val midPos = computeBoneWorldPos(skeleton, pose, 2)
        val dx = midPos.x
        val dy = midPos.y - 1.35f
        val dz = midPos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        assertTrue(
            dist >= sphereRadius + hitRadius - 0.01f,
            "Spring bone particle penetrated head collider: dist=$dist < ${sphereRadius + hitRadius}",
        )
    }

    private fun buildHangingHairSkeleton(): Skeleton {
        val unitScale = Vec3f(1f, 1f, 1f)
        val head = Bone(Vec3f(0f, 1.6f, 0f), Quat(), unitScale, null, listOf(1), "Head")
        val hairRoot = Bone(Vec3f(0f, 0f, -0.22f), Quat(), unitScale, null, listOf(2), "Hair_0")
        val hairMid = Bone(Vec3f(0f, -0.25f, 0f), Quat(), unitScale, null, listOf(3), "Hair_1")
        val hairTip = Bone(Vec3f(0f, -0.25f, 0f), Quat(), unitScale, null, emptyList(), "Hair_2")
        return Skeleton(bones = listOf(head, hairRoot, hairMid, hairTip), roots = listOf(0))
    }

    private fun computeBoneWorldPos(skeleton: Skeleton, pose: AnimationPose, boneIndex: Int): Vec3f {
        val ws = IkPoseWorkspace(skeleton, intArrayOf(boneIndex))
        ws.evaluatePose(pose)
        val out = Vec3f()
        ws.readChainWorldPos(0, out)
        return out
    }
}
