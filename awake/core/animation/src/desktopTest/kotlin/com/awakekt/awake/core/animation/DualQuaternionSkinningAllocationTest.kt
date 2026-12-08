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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

/** Verifies per-frame Dual-Quaternion Skinning palette builds allocate zero bytes on the hot path. */
class DualQuaternionSkinningAllocationTest {
    @Test
    fun dualQuaternionPalettesAllocateNothingPerFrame() {
        val bones = List(16) { i ->
            Bone(
                translation = Vec3f(0f, if (i == 0) 0f else 0.2f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3f.ONE,
                matrix = null,
                children = if (i < 15) listOf(i + 1) else emptyList(),
                name = "Bone$i",
            )
        }
        val skeleton = Skeleton(bones, roots = listOf(0))
        val skin = Skin(joints = (0 until 16).toList(), inverseBindMatrices = List(16) { Mat4() })
        val pose = AnimationPose(skeleton)
        val compactBuf = FloatArray(16 * DualQuaternionSkinning.FLOATS_PER_JOINT)
        val gpuSlotBuf = FloatArray(16 * DualQuaternionSkinning.MATRIX_SLOT_FLOATS)
        val tmpPos = Vec3f(0f, 0.2f, 0f)
        val tmpRot = Quat()

        fun step(count: Int) = repeat(count) { f ->
            val a = f * 0.03f
            tmpRot.x = 0f
            tmpRot.y = sin(a * 0.5f)
            tmpRot.z = 0f
            tmpRot.w = cos(a * 0.5f)
            pose.setBoneTransform(4, tmpPos, tmpRot)
            pose.dualQuaternionPalette(skin, compactBuf)
            pose.jointPalette(skin, gpuSlotBuf, SkinningMode.DualQuaternion)
        }

        step(WARMUP_FRAMES)
        assertAllocatesNothing(
            readAllocation(MEASURED_FRAMES) { step(MEASURED_FRAMES) },
            "AnimationPose.dualQuaternionPalette + jointPalette(DualQuaternion)",
        )
    }

    private companion object {
        const val WARMUP_FRAMES = 2_000
        const val MEASURED_FRAMES = 600
    }
}
