/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.testing.rasterizeToPixelMap
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.FrameOutput
import com.awakekt.awake.compose.ui.semantics.SemanticsNode
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.capture.RgbaSample
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Correctness coverage for placement-only followers, pinned arrow rotation without recomposition,
 * hidden/offscreen transitions, viewport resize and density changes, dynamic surface updates, and
 * overlay teardown cleanup (#1512).
 */
class CanvasFollowerPlacementLifecycleTest {
    @Test
    fun pinnedArrowRotatesAndRepositionsWithoutComposingOrMeasuring() {
        var targetX = 1200f
        var targetY = 180f
        val resolver = object : CanvasResolver {
            override fun project(target: String, offset: Vec3f): CanvasProjection =
                CanvasProjection(targetX, targetY, distance = 12f)
        }
        val marker = CanvasElement().apply {
            kind = CanvasElementKind.Panel
            follow = "beacon"
            width = 40f
            height = 40f
            background = "#2244AA"
            followRules = CanvasFollowRules(pinToEdge = true, edgeMargin = 8f)
        }
        val arrow = CanvasElement().apply {
            kind = CanvasElementKind.Panel
            followArrow = true
            width = 10f
            height = 10f
            background = "#FFCC00"
        }
        val items = listOf(CanvasItem(1, marker), CanvasItem(2, arrow, marker))

        fun runOrbit(verify: Boolean): Pair<Int, Int> {
            val host = skippingHost(verify = verify)
            targetX = 1200f
            targetY = 180f
            repeat(SETTLE) { host.frame(FrameInput(WIDTH, HEIGHT)) { CanvasOverlay(items, resolver = resolver) } }
            var composedOrMeasured = 0
            val seenAngles = HashSet<Int>()
            for (step in 1..ORBIT_STEPS) {
                val theta = (step.toDouble() / ORBIT_STEPS) * 2.0 * PI
                targetX = (WIDTH / 2f) + (cos(theta) * ORBIT_RADIUS).toFloat()
                targetY = (HEIGHT / 2f) + (sin(theta) * ORBIT_RADIUS).toFloat()
                val out = host.frame(FrameInput(WIDTH, HEIGHT)) { CanvasOverlay(items, resolver = resolver) }
                if (!verify && (host.frameCounts.composed || host.frameCounts.measured)) composedOrMeasured++
                val markerNode = assertNotNull(out.semantics.findTag("canvas-element-1"), "pinned marker must stay laid out")
                val arrowNode = assertNotNull(out.semantics.findTag("canvas-element-2"), "pinned arrow must stay laid out")
                assertTrue(marker.pinned, "marker must remain pinned along orbit")
                assertEquals(marker.pinAngle, arrow.arrowAngle, 0.01f, "placement must keep arrowAngle synced")
                seenAngles += (marker.pinAngle / 45f).toInt()
                // Arrow must sit on the marker's perimeter box (within half its own size).
                assertTrue(
                    arrowNode.x in (markerNode.x - arrowNode.width)..(markerNode.x + markerNode.width),
                    "arrow x=${arrowNode.x} outside marker [${markerNode.x}..${markerNode.x + markerNode.width}]",
                )
                assertTrue(
                    arrowNode.y in (markerNode.y - arrowNode.height)..(markerNode.y + markerNode.height),
                    "arrow y=${arrowNode.y} outside marker [${markerNode.y}..${markerNode.y + markerNode.height}]",
                )
            }
            assertTrue(seenAngles.size >= 4, "orbit should traverse all quadrants, saw $seenAngles")
            val stale = host.staleSkips
            host.dispose()
            return composedOrMeasured to stale
        }

        val (composedOrMeasured, _) = runOrbit(verify = false)
        assertEquals(0, composedOrMeasured, "changing pinAngle while pinned must neither compose nor measure")
        val (_, staleSkips) = runOrbit(verify = true)
        assertEquals(0, staleSkips, "skipped frames while rotating a pinned arrow must match composed frames")
    }

    @Test
    fun hiddenAndOffscreenTransitionsUpdateBoundsHitTestingAndVisualsOnTheSameFrame() {
        var pointX = -400f
        var pointY = 160f
        val resolver = object : CanvasResolver {
            override fun project(target: String, offset: Vec3f): CanvasProjection =
                CanvasProjection(pointX, pointY, distance = 8f)
        }
        val button = CanvasElement().apply {
            kind = CanvasElementKind.Button
            follow = "npc"
            width = 48f
            height = 24f
            background = "#22AA44"
        }
        val items = listOf(CanvasItem(1, button))
        val host = skippingHost(verify = false)

        fun step(
            x: Int = FrameInput.UNKNOWN_POINTER,
            y: Int = FrameInput.UNKNOWN_POINTER,
            pressed: Boolean = false,
            down: Boolean = false,
            released: Boolean = false,
        ): FrameOutput = host.frame(
            FrameInput(WIDTH, HEIGHT, pointerX = x, pointerY = y, pointerPressed = pressed, pointerDown = down, pointerReleased = released),
        ) {
            CanvasOverlay(items, resolver = resolver)
        }

        fun click(x: Int, y: Int): Boolean {
            button.consumePress()
            step(x, y)
            step(x, y, pressed = true, down = true)
            step(x, y, released = true)
            return button.consumePress()
        }

        // Starts offscreen: hidden, no semantics, no bounds.
        repeat(SETTLE) { step() }
        assertNull(step().semantics.findTag("canvas-element-1"))
        assertNull(button.screenBounds)

        // Enters screen: appears on the exact same frame, renders green, and takes clicks.
        pointX = 240f
        val appeared = step()
        val node = assertNotNull(appeared.semantics.findTag("canvas-element-1"), "follower must appear on same frame")
        assertNotNull(button.screenBounds, "visible follower must publish screenBounds")
        val cx = node.x + node.width / 2
        val cy = node.y + node.height / 2
        val pixels = appeared.primitives.rasterizeToPixelMap(WIDTH, HEIGHT, background = Color.Black)
        assertEquals(RgbaSample(0x22, 0xAA, 0x44, 255), pixels.sample(cx, cy), "visible follower must draw its fill")
        assertTrue(click(cx, cy), "visible follower must accept clicks")

        // Hidden via visible = false: disappears cleanly and misses clicks.
        button.visible = false
        host.invalidate()
        val hidden = step()
        assertNull(hidden.semantics.findTag("canvas-element-1"))
        assertNull(button.screenBounds)
        assertFalse(click(cx, cy), "hidden follower must not take clicks")

        // Re-shown at a new coordinate: appears at the new location and accepts clicks there.
        pointX = 420f
        button.visible = true
        host.invalidate()
        val reshown = step()
        val movedNode = assertNotNull(reshown.semantics.findTag("canvas-element-1"))
        val newCx = movedNode.x + movedNode.width / 2
        val newCy = movedNode.y + movedNode.height / 2
        assertTrue(newCx > cx + 100, "reshown follower must land at updated coordinate ($newCx vs $cx)")
        assertTrue(click(newCx, newCy), "reshown follower must accept clicks at new position")
        assertFalse(click(cx, cy), "reshown follower must not take clicks at old position")
        host.dispose()
    }

    @Test
    fun viewportResizeAndDensityChangeKeepFollowerGeometryAndHitTestingAccurate() {
        var pointX = 200f
        var pointY = 120f
        val resolver = object : CanvasResolver {
            override fun project(target: String, offset: Vec3f): CanvasProjection =
                CanvasProjection(pointX, pointY, distance = 10f)
        }
        val button = CanvasElement().apply {
            kind = CanvasElementKind.Button
            follow = "unit"
            width = 40f
            height = 20f
            background = "#CC3344"
        }
        val items = listOf(CanvasItem(1, button))
        val host = skippingHost(verify = true)

        // Start at 640x360, density 1x.
        repeat(SETTLE) { host.frame(FrameInput(WIDTH, HEIGHT)) { CanvasOverlay(items, resolver = resolver) } }
        val baseOut = host.frame(FrameInput(WIDTH, HEIGHT)) { CanvasOverlay(items, resolver = resolver) }
        val baseNode = assertNotNull(baseOut.semantics.findTag("canvas-element-1"))
        assertEquals(40, baseNode.width)
        assertEquals(20, baseNode.height)

        // Resize viewport to 960x540 and raise density to 2x.
        host.density = 2f
        pointX = 500f
        pointY = 260f
        val hiDpiOut = host.frame(FrameInput(960, 540)) { CanvasOverlay(items, resolver = resolver) }
        val hiDpiNode = assertNotNull(hiDpiOut.semantics.findTag("canvas-element-1"))
        assertEquals(80, hiDpiNode.width, "width in px must double at 2x density")
        assertEquals(40, hiDpiNode.height, "height in px must double at 2x density")
        val bounds = assertNotNull(button.screenBounds)
        assertEquals(40f, bounds.width, 0.01f, "screenBounds stays in canvas dp units")
        assertEquals(20f, bounds.height, 0.01f, "screenBounds stays in canvas dp units")

        // Move under 2x density without composing: clicks hit the new 2x box.
        pointX = 620f
        val movedOut = host.frame(FrameInput(960, 540)) { CanvasOverlay(items, resolver = resolver) }
        val movedNode = assertNotNull(movedOut.semantics.findTag("canvas-element-1"))
        val hitX = movedNode.x + movedNode.width / 2
        val hitY = movedNode.y + movedNode.height / 2
        button.consumePress()
        host.frame(FrameInput(960, 540, pointerX = hitX, pointerY = hitY, pointerPressed = true, pointerDown = true)) {
            CanvasOverlay(items, resolver = resolver)
        }
        host.frame(FrameInput(960, 540, pointerX = hitX, pointerY = hitY, pointerReleased = true)) {
            CanvasOverlay(items, resolver = resolver)
        }
        assertTrue(button.consumePress(), "click must hit moved follower after resize and density change")
        assertEquals(0, host.staleSkips, "resize and density change must produce zero stale skips")
        host.dispose()
    }

    @Test
    fun cachedElementViewUpdatesImmediatelyWhenSurfacePropertiesOrOverlayLifecycleChange() {
        val panel = CanvasElement().apply {
            kind = CanvasElementKind.Panel
            offsetX = 10f
            offsetY = 10f
            width = 60f
            height = 40f
            background = "#00000000"
        }
        val items = listOf(CanvasItem(1, panel))
        val host = ComposeHost()
        var showOverlay = true

        fun render(): FrameOutput = host.frame(FrameInput(200, 120)) {
            if (showOverlay) CanvasOverlay(items)
        }

        // Default transparent background renders black backdrop with no opaque fill quad.
        val transparentPixels = render().primitives.rasterizeToPixelMap(200, 120, background = Color.Black)
        assertEquals(RgbaSample(0, 0, 0, 255), transparentPixels.sample(40, 30))

        // Mutating background, alpha, and border must invalidate cached CanvasElementViewState immediately.
        panel.background = "#00CC66"
        val greenPixels = render().primitives.rasterizeToPixelMap(200, 120, background = Color.Black)
        assertEquals(RgbaSample(0x00, 0xCC, 0x66, 255), greenPixels.sample(40, 30))

        panel.alpha = 0.5f
        val fadedPixels = render().primitives.rasterizeToPixelMap(200, 120, background = Color.Black)
        assertTrue(fadedPixels.sample(40, 30).g in 96..108, "alpha=0.5 must dim green fill, got ${fadedPixels.sample(40, 30)}")

        // Unmounting CanvasOverlay invokes RememberObserver.onForgotten() cleanly, and remounting works.
        showOverlay = false
        val unmounted = render()
        assertNull(unmounted.semantics.findTag("canvas-element-1"))

        showOverlay = true
        panel.alpha = 1f
        panel.background = "#3366FF"
        val remountedPixels = render().primitives.rasterizeToPixelMap(200, 120, background = Color.Black)
        assertEquals(RgbaSample(0x33, 0x66, 0xFF, 255), remountedPixels.sample(40, 30))
        host.dispose()
    }

    private fun skippingHost(verify: Boolean) = ComposeHost().apply {
        skipUnchangedComposition = true
        skipUnchangedMeasure = true
        retainUnchangedDraw = true
        verifySkippedCompositions = verify
    }

    private fun List<SemanticsNode>.findTag(tag: String): SemanticsNode? =
        firstNotNullOfOrNull { if (it.testTag == tag) it else it.children.findTag(tag) }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 360
        const val SETTLE = 6
        const val ORBIT_STEPS = 24
        const val ORBIT_RADIUS = 700.0
    }
}
