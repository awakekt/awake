/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.math.sin
import kotlin.test.Test

/** Solving Spline and Ribbon IK every frame allocates nothing once constructed. */
class SplineIkAllocationTest {
    private val bones = List(9) { i ->
        Bone(
            translation = if (i == 0) Vec3f(0f, 0f, 0f) else Vec3f(0f, 0.5f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3f(1f, 1f, 1f),
            matrix = null,
            children = if (i < 8) listOf(i + 1) else emptyList(),
            name = "seg_$i",
        )
    }
    private val skeleton = Skeleton(bones, roots = listOf(0))
    private val chain = List(9) { it }
    private val skin = Skin(
        joints = chain,
        inverseBindMatrices = List(9) { i -> Mat4().apply { m13 = -i * 0.5f } },
    )

    @Test
    fun solvingSplineAndRibbonIkEveryFrameAllocatesNothing() {
        val solver = SplineIkSolver(
            skeleton,
            chain,
            SplineIkConfig(stretchMode = SplineStretchMode.StretchVolumePreserving),
        )
        val pose = AnimationPose(skeleton)
        val palette = FloatArray(skin.joints.size * 16)
        val controls = listOf(
            Vec3f(0f, 0f, 0f),
            Vec3f(0.8f, 1.3f, 0.2f),
            Vec3f(-0.7f, 2.7f, -0.2f),
            Vec3f(0.5f, 4.2f, 0.1f),
        )
        val twists = floatArrayOf(0f, 0.4f, 1.1f, 2.2f)
        val rootUp = Vec3f(0f, 0f, 1f)
        val sampleOut = Vec3f()

        fun frames(count: Int) = repeat(count) { frame ->
            val t = frame * 0.05f
            controls[1].set(sin(t), 1.3f, 0.2f)
            controls[2].set(-sin(t * 0.7f), 2.7f, -0.2f)
            controls[3].set(sin(t * 1.3f) * 0.6f, 4.2f + sin(t) * 0.4f, 0.1f)
            if (frame % 2 == 0) {
                solver.solve(pose, controls, rootUp, startTwistRadians = 0f, endTwistRadians = 1.5f)
            } else {
                solver.solveRibbon(pose, controls, twists, rootUp)
            }
            solver.sampleCurve(0.5f, sampleOut)
            pose.jointPalette(skin, palette)
        }

        frames(WARMUP_FRAMES)
        assertAllocatesNothing(readAllocation(MEASURED_FRAMES) { frames(MEASURED_FRAMES) }, "a Spline/Ribbon IK solve")
    }

    private companion object {
        const val WARMUP_FRAMES = 2_000
        const val MEASURED_FRAMES = 600
    }
}
