/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameClock
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Vec3f
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Lifecycle and cache-invalidation tests for [CanvasOverlayState] and [CanvasElementViewState],
 * verifying that forgetting an overlay releases retained image copies, tooltip targets, follower
 * plans, and tree references, and that each modifier sub-chain reuses and invalidates accurately.
 */
class CanvasOverlayLifecycleCleanupTest {
    @Test
    fun overlayStateOnForgottenReleasesPremultipliedTooltipsFollowersViewportAndTree() {
        val state = CanvasOverlayState()
        val bitmap = ImageBitmap(
            width = 1,
            height = 1,
            pixels = byteArrayOf(200.toByte(), 100.toByte(), 50.toByte(), 128.toByte()),
        )
        val images = mapOf("fx/spark.png" to bitmap)
        val hovered = CanvasElement().apply {
            kind = CanvasElementKind.Panel
            tooltip = "hint.label"
            follow = "unit-1"
            width = 40f
            height = 20f
        }
        val items = listOf(CanvasItem(1, hovered))
        val resolver = object : CanvasResolver {
            override fun project(target: String, offset: Vec3f): CanvasProjection =
                CanvasProjection(120f, 80f, distance = 5f)
        }
        val clock = FrameClock()
        val limits = listOf(CanvasFollowLimit(max = 10, rankBy = CanvasFollowRank.Distance))

        state.particleClock.frameClock = clock
        state.premultiplied.of(images, bitmap)
        state.tooltips.moved(12f, 24f)
        state.tooltips.update(hovered, 1.0f)
        state.tree.bindResources(images, emptyMap(), null)
        state.tree.bindFrame(items, showTouchControls = false, resolver = resolver, controls = CanvasControls.Default)
        state.scaledModifier(clock, 640f, 360f, 1f, limits)
        state.tree.planFollowersOnce(clock.frame, state.followerViewport, state.particleClock)

        assertEquals(1, state.premultiplied.size)
        assertSame(hovered, state.tooltips.currentTarget)
        assertTrue(state.tooltips.waits(null))
        assertTrue(state.followers.planList.isNotEmpty())
        assertEquals(1, state.followerViewport.limits.size)
        assertEquals(1, state.tree.items.size)
        assertEquals(1, state.tree.images.size)

        state.onForgotten()

        assertEquals(0, state.premultiplied.size, "onForgotten must clear premultiplied bitmap copies")
        assertNull(state.tooltips.currentTarget, "onForgotten must release retained tooltip target element")
        assertFalse(state.tooltips.waits(null), "cleared tooltip state must not retain a prior hovered target")
        assertTrue(state.followers.planList.isEmpty(), "onForgotten must clear follower plans")
        assertTrue(state.followerViewport.limits.isEmpty(), "onForgotten must clear follower viewport limits")
        assertTrue(state.tree.items.isEmpty(), "onForgotten must clear retained tree items")
        assertTrue(state.tree.images.isEmpty(), "onForgotten must clear retained tree images")
        assertNull(state.particleClock.frameClock, "onForgotten must drop the frame clock reference")
    }

    @Test
    fun elementViewStateReusesAndInvalidatesAcrossTransformSurfaceAndInputSubChains() {
        val host = ComposeHost()
        val viewState = CanvasElementViewState()
        val tree = CanvasTree()
        val element = CanvasElement().apply {
            kind = CanvasElementKind.Panel
            width = 60f
            height = 30f
            background = "#2244AA"
        }
        val baseModifier = Modifier
        var resolved = ResolvedCanvasState(
            fill = ResolvedCanvasFill.Solid(Color(0.1f, 0.3f, 0.7f, 1f)),
            images = emptyList(),
            borderColor = null,
            textColor = Color.White,
            shadow = null,
            alpha = 1f,
            scale = 1f,
        )

        fun update(): Modifier {
            host.frame(FrameInput(320, 200)) {
                viewState.updateModifiers(element, baseModifier, tree, resolved)
            }
            return viewState.styledModifier
        }

        val initial = update()
        assertSame(initial, update(), "steady inputs must return the exact cached styledModifier instance")

        // Stage 3 (input) change invalidates styledModifier.
        element.draggable = true
        val afterInput = update()
        assertNotSame(initial, afterInput, "draggable change must invalidate input sub-chain")
        assertSame(afterInput, update())

        // Stage 2 (surface) change invalidates surface + downstream input sub-chain.
        element.alpha = 0.5f
        val afterSurface = update()
        assertNotSame(afterInput, afterSurface, "alpha change must invalidate surface sub-chain")
        assertSame(afterSurface, update())

        // Stage 1 (placement/transform) change invalidates transform + downstream sub-chains.
        element.style = element.style.copy(rotation = 20f)
        val afterTransform = update()
        assertNotSame(afterSurface, afterTransform, "rotation change must invalidate transform sub-chain")
        assertSame(afterTransform, update())

        // Scale change on resolved state invalidates transform sub-chain.
        resolved = resolved.copy(scale = 1.25f)
        val afterScale = update()
        assertNotSame(afterTransform, afterScale, "scale change must invalidate transform sub-chain")

        viewState.onForgotten()
        assertSame(Modifier, viewState.styledModifier)
        assertSame(Modifier, viewState.unstyledModifier)
        host.dispose()
    }
}
