/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.controls.camera

import com.awakekt.awake.ecs.World
import com.awakekt.awake.scene.rendering.mesh.DitherFade
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DitherFadeTrackerTest {

    @Test
    fun appliesBuffersAndRemovesDitherFadeWhenNoLongerNear() {
        val world = World()
        val ditherType = world.typeId(DitherFade::class)
        val mesh = world.create()
        val tracker = DitherFadeTracker()

        // Frame 1: apply queues add; component appears only on flush.
        tracker.beginFrame()
        tracker.apply(world, mesh, 0.4f, ditherType)
        assertNull(world.get<DitherFade>(mesh, ditherType), "must defer structural add until flush")
        tracker.flush(world, ditherType)
        assertEquals(0.4f, assertNotNull(world.get<DitherFade>(mesh, ditherType)).opacity)
        assertEquals(1, tracker.trackedCount)

        // Frame 2: updates in-place on existing component.
        tracker.beginFrame()
        tracker.apply(world, mesh, 0.2f, ditherType)
        assertEquals(0.2f, world.get<DitherFade>(mesh, ditherType)?.opacity)
        tracker.flush(world, ditherType)

        // Frame 3: not applied -> component removed on flush.
        tracker.beginFrame()
        tracker.flush(world, ditherType)
        assertNull(world.get<DitherFade>(mesh, ditherType))
        assertEquals(0, tracker.trackedCount)
    }

    @Test
    fun composesWithExternalOccluderFadeAndRestoresExternalOpacity() {
        val world = World()
        val ditherType = world.typeId(DitherFade::class)
        val mesh = world.create()
        world.add(mesh, ditherType, DitherFade(0.5f))
        val tracker = DitherFadeTracker()

        // Near fade (0.25) is lower than external occluder fade (0.5) -> writes 0.25.
        tracker.beginFrame()
        tracker.apply(world, mesh, 0.25f, ditherType)
        tracker.flush(world, ditherType)
        assertEquals(0.25f, world.get<DitherFade>(mesh, ditherType)?.opacity)

        // Near fade (0.8) is higher than external (0.5) -> preserves 0.5.
        tracker.beginFrame()
        tracker.apply(world, mesh, 0.8f, ditherType)
        tracker.flush(world, ditherType)
        assertEquals(0.5f, world.get<DitherFade>(mesh, ditherType)?.opacity)

        // Near fade clears -> restores external 0.5 rather than removing DitherFade.
        tracker.beginFrame()
        tracker.flush(world, ditherType)
        assertEquals(0.5f, world.get<DitherFade>(mesh, ditherType)?.opacity)
        assertEquals(0, tracker.trackedCount)
    }

    @Test
    fun preservesNewerExternalOpacityWhenExternallyOverwritten() {
        val world = World()
        val ditherType = world.typeId(DitherFade::class)
        val mesh = world.create()
        val tracker = DitherFadeTracker()

        tracker.beginFrame()
        tracker.apply(world, mesh, 0.6f, ditherType)
        tracker.flush(world, ditherType)

        // External system overwrites opacity to 0.3 before next frame.
        world.get<DitherFade>(mesh, ditherType)!!.opacity = 0.3f

        tracker.beginFrame()
        tracker.flush(world, ditherType)
        assertEquals(0.3f, world.get<DitherFade>(mesh, ditherType)?.opacity, "external overwrite must not be erased")
    }
}
