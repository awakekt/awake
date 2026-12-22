/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.camera

import com.awakekt.awake.core.math.Lens
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraNearSlabTest {

    private fun lens(eyeZ: Float, near: Float = 0.1f): Lens = Lens(
        eye = Vec3f(0f, 1.2f, eyeZ),
        center = Vec3f(0f, 1.2f, 0f),
        up = Vec3f(0f, 1f, 0f),
        fovYRadians = (PI / 3.0).toFloat(),
        near = near,
        far = 100f,
    )

    @Test
    fun prepareRejectsDegenerateEyeEqualsCenter() {
        val slab = CameraNearSlab()
        val degenerate = Lens(
            eye = Vec3f(1f, 2f, 3f),
            center = Vec3f(1f, 2f, 3f),
            up = Vec3f(0f, 1f, 0f),
            fovYRadians = 1f,
            near = 0.1f,
            far = 100f,
        )
        assertFalse(slab.prepare(degenerate))
    }

    @Test
    fun opacityRemainsFullFarAwayAndFadesMonotonicallyToZeroBeforeNearClip() {
        val slab = CameraNearSlab()
        val characterPos = Vec3f(0f, 1.0f, 0f)

        assertTrue(slab.prepare(lens(eyeZ = 4.0f)))
        assertEquals(1f, slab.capsuleOpacity(characterPos))

        assertTrue(slab.prepare(lens(eyeZ = 0.72f)))
        val midOpacity = slab.capsuleOpacity(characterPos)
        assertTrue(midOpacity in 0.01f..0.99f, "expected partial fade near threshold, got $midOpacity")

        assertTrue(slab.prepare(lens(eyeZ = 0.45f)))
        val closeOpacity = slab.capsuleOpacity(characterPos)
        assertTrue(closeOpacity < midOpacity, "opacity must decrease as camera approaches: $closeOpacity vs $midOpacity")
        assertEquals(0f, closeOpacity, "must reach full transparency before near plane clips capsule")
    }

    @Test
    fun capsuleClearanceHandlesVerticalLookWithoutNaN() {
        val slab = CameraNearSlab()
        val topDown = Lens(
            eye = Vec3f(0f, 3.0f, 0f),
            center = Vec3f(0f, 0.0f, 0f),
            up = Vec3f(0f, 1f, 0f),
            fovYRadians = 1f,
            near = 0.2f,
            far = 50f,
        )
        assertTrue(slab.prepare(topDown))
        val clearance = slab.capsuleClearance(0f, 0f, 1.8f, 0f, 0.4f)
        assertTrue(clearance.isFinite() && clearance > 0f, "expected finite positive clearance, got $clearance")
    }

    @Test
    fun rejectsInvalidConfiguration() {
        assertFailsWith<IllegalArgumentException> { CameraNearSlab(fadeStart = 0.1f, fadeEnd = 0.2f) }
        assertFailsWith<IllegalArgumentException> { CameraNearSlab(assumedAspect = 0f) }
        assertFailsWith<IllegalArgumentException> { CameraNearSlab(minCapsuleRadius = -0.1f) }
        assertFailsWith<IllegalArgumentException> { CameraNearSlab(headPadding = -0.1f) }
    }
}
