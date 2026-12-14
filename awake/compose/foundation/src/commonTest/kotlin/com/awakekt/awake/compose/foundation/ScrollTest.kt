/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation

import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.graphics.Painter
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.PointerFrame
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val red = Color(1f, 0f, 0f, 1f)

/** A 100-tall viewport over 250 of content: three 50px rows plus two 50px gaps' worth of boxes. */
private fun scroller(state: ScrollState, viewport: Int = 100, rows: Int = 5): LayoutNode {
    val root = LayoutNode(ColumnMeasurePolicy())
    composeInto(root) {
        Column(Modifier.size(100.dp, viewport.dp).verticalScroll(state)) {
            repeat(rows) { Spacer(Modifier.size(100.dp, 50.dp).background(red)) }
        }
    }
    // Room for the viewport the caller asked for: a Column hands its own bound down, so a root
    // shorter than the scroller would clamp the scroller rather than let it overhang.
    root.layoutTree(Constraints.of(0, 200, 0, viewport.coerceAtLeast(200)))
    return root
}

class ScrollStateTest {

    @Test
    fun scrollingIsClampedToTheContent() {
        val state = ScrollState()
        scroller(state)

        assertEquals(150, state.maxValue, "250 of content in a 100 viewport")
        assertEquals(100, state.viewportSize)
        assertEquals(0, state.scrollBy(-10), "scrolled above the top")
        assertEquals(150, state.scrollBy(9999), "scrolled past the end")
        assertEquals(150, state.value)
    }

    @Test
    fun scrollByReportsWhatItConsumed() {
        // The remainder is what lets an outer scrollable take over at the boundary.
        val state = ScrollState()
        scroller(state)
        state.scrollBy(140)

        assertEquals(10, state.scrollBy(50), "consumed more than was left")
    }

    @Test
    fun contentShrinkingPullsTheOffsetBack() {
        // Otherwise the offset stays past the new end and the viewport shows blank space with no
        // way to scroll back into content.
        val state = ScrollState()
        scroller(state, rows = 5)
        state.scrollBy(150)
        assertEquals(150, state.value)

        scroller(state, rows = 3)

        assertEquals(50, state.value, "the offset outlived the content it pointed at")
    }

    @Test
    fun anUnscrollableContentReportsNoRange() {
        val state = ScrollState()
        scroller(state, viewport = 300)

        assertEquals(0, state.maxValue)
        assertFalse(state.canScrollForward)
        assertFalse(state.canScrollBackward)
    }

    @Test
    fun theEdgesAreReportedSeparately() {
        val state = ScrollState()
        scroller(state)

        assertTrue(state.canScrollForward)
        assertFalse(state.canScrollBackward)

        state.scrollBy(150)
        assertFalse(state.canScrollForward)
        assertTrue(state.canScrollBackward)
    }
}

class ScrollLayoutTest {

    @Test
    fun theNodeIsViewportSizedNotContentSized() {
        // If it reported its content's height, a Column would hand it all the room and it would
        // never scroll -- the failure would look like "scrolling does nothing".
        val root = scroller(ScrollState())

        assertEquals(100, root.children[0].height)
    }

    @Test
    fun scrollingMovesTheContentUnderTheViewport() {
        val state = ScrollState()
        val root = scroller(state)
        // Rows fully outside the viewport are culled (see `DrawScope.isFullyOutsideActiveClip`),
        // so the row count differs before/after and list position no longer identifies a row --
        // its scroll-independent position (painted y + the scroll value at capture) still does.
        val before = Painter().paint(root).filterIsInstance<UiDrawPrimitive.Quad>()
            .associateBy({ it.y + state.value }, { it.y })

        state.scrollBy(60)
        root.layoutTree(Constraints.of(0, 200, 0, 200))
        val after = Painter().paint(root).filterIsInstance<UiDrawPrimitive.Quad>()
            .associateBy({ it.y + state.value }, { it.y })

        val visibleBeforeAndAfter = before.keys.intersect(after.keys)
        assertTrue(visibleBeforeAndAfter.isNotEmpty(), "expected at least one row visible before and after scrolling")
        visibleBeforeAndAfter.forEach { rowId ->
            assertEquals(before.getValue(rowId) - 60f, after.getValue(rowId))
        }
    }

    @Test
    fun overflowIsClipped() {
        // An unclipped scroller paints across whatever sits beside it, and the symptom reads as a
        // z-order bug rather than a missing clip.
        val root = scroller(ScrollState())
        val primitives = Painter().paint(root)

        assertTrue(primitives.any { it is UiDrawPrimitive.ClipPush }, "nothing clipped the overflow")
        assertTrue(primitives.any { it is UiDrawPrimitive.ClipPop }, "the clip was never popped")
    }
}

/** Scroll through the real frame loop, which is where wheel events actually arrive. */
class ScrollThroughFrameTest {

    @Test
    fun aTouchSwipeScrollsAcrossFramesAndCancelsThePressedChild() {
        listOf(1f, 2f).forEach { density ->
            val state = ScrollState()
            val interaction = InteractionSource()
            var clicks = 0
            val host = ComposeHost(density)
            val content: context(Composer)
            () -> Unit = {
                Column(Modifier.size(100.dp).verticalScroll(state)) {
                    Spacer(Modifier.size(100.dp, 300.dp).clickable(interaction) { clicks++ })
                }
            }
            fun frame(y: Int, down: Boolean = true) = host.frame(
                FrameInput(200, 200, pointers = listOf(PointerFrame(1, 25, y, down))),
                content,
            )
            host.frame(FrameInput(200, 200), content)
            frame(80)
            assertTrue(interaction.isPressed)
            frame(60)
            frame(40)
            frame(20, down = false)
            assertTrue(state.value > 0, "finger drag did not scroll at density $density")
            assertEquals(0, clicks, "swipe activated the row under the finger")
            assertFalse(interaction.isPressed, "swipe left the child stuck in its pressed state")
        }
    }

    @Test
    fun aTapWithSmallFingerJitterStillClicksWithoutScrolling() {
        val state = ScrollState()
        var clicks = 0
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp).verticalScroll(state)) {
                Spacer(Modifier.size(100.dp, 300.dp).clickable { clicks++ })
            }
        }
        host.frame(FrameInput(200, 200), content)
        listOf(PointerFrame(1, 20, 40, true), PointerFrame(1, 20, 37, true), PointerFrame(1, 20, 37, false)).forEach {
            host.frame(FrameInput(200, 200, pointers = listOf(it)), content)
        }
        assertEquals(1, clicks)
        assertEquals(0, state.value)
    }

    @Test
    fun horizontalTouchScrollAndVerticalScrollRespectTheirAxes() {
        val horizontal = ScrollState()
        val vertical = ScrollState()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp).verticalScroll(vertical)) {
                Row(Modifier.size(100.dp, 60.dp).horizontalScroll(horizontal)) {
                    Spacer(Modifier.size(300.dp, 60.dp))
                }
                Spacer(Modifier.size(100.dp, 240.dp))
            }
        }
        host.frame(FrameInput(200, 200), content)
        listOf(PointerFrame(1, 80, 30, true), PointerFrame(1, 40, 30, true), PointerFrame(1, 20, 30, false)).forEach {
            host.frame(FrameInput(200, 200, pointers = listOf(it)), content)
        }
        assertTrue(horizontal.value > 0)
        assertEquals(0, vertical.value, "horizontal gesture moved the vertical ancestor")
    }

    private fun hostWith(state: ScrollState): Pair<
        ComposeHost,
        context(Composer)
        () -> Unit,
        > {
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp, 100.dp).verticalScroll(state)) {
                repeat(5) { Spacer(Modifier.size(100.dp, 50.dp).background(red)) }
            }
        }
        return host to content
    }

    private fun wheel(delta: Float) =
        FrameInput(viewportWidth = 200, viewportHeight = 200, pointerX = 10, pointerY = 10, scrollDeltaY = delta)

    private val still = FrameInput(viewportWidth = 200, viewportHeight = 200, pointerX = 10, pointerY = 10)

    @Test
    fun aWheelOverTheListScrollsIt() {
        val state = ScrollState()
        val (host, content) = hostWith(state)
        host.frame(still, content)

        host.frame(wheel(-1f), content)

        assertTrue(state.value > 0, "the wheel did not reach the scroller")
    }

    @Test
    fun theFrameReportsThatTheUiTookTheWheel() {
        // Gameplay reads this to know the wheel was not meant for it -- zooming a camera while
        // scrolling a list is the bug it prevents.
        val state = ScrollState()
        val (host, content) = hostWith(state)
        host.frame(still, content)

        val output = host.frame(wheel(-1f), content)

        assertTrue(output.ownership.isScrollConsumed)
        assertTrue(output.ownership.isOverScrollable)
    }

    @Test
    fun aWheelAtTheEndIsNotConsumed() {
        // Otherwise a list pinned at its end swallows the wheel forever and an outer scrollable --
        // or the camera behind it -- can never take over.
        val state = ScrollState()
        val (host, content) = hostWith(state)
        host.frame(still, content)
        repeat(20) { host.frame(wheel(-1f), content) }

        val output = host.frame(wheel(-1f), content)

        assertEquals(150, state.value, "not actually at the end")
        assertFalse(output.ownership.isScrollConsumed, "the UI kept swallowing the wheel at the end")
    }

    @Test
    fun aWheelAwayFromTheListIsNotOverAScrollable() {
        val state = ScrollState()
        val (host, content) = hostWith(state)
        host.frame(still, content)

        val output = host.frame(
            FrameInput(viewportWidth = 200, viewportHeight = 200, pointerX = 190, pointerY = 190, scrollDeltaY = -1f),
            content,
        )

        assertFalse(output.ownership.isOverScrollable)
        assertEquals(0, state.value)
    }

    @Test
    fun nestedScrollConsumesTheInnerRangeThenBubblesTheRemainder() {
        val outer = ScrollState()
        val inner = ScrollState()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp, 100.dp).verticalScroll(outer)) {
                Column(Modifier.size(100.dp, 50.dp).verticalScroll(inner)) {
                    repeat(2) { Spacer(Modifier.size(100.dp, 50.dp)) }
                }
                Spacer(Modifier.size(100.dp, 200.dp))
            }
        }
        host.frame(still, content)

        host.frame(wheel(-2f), content)

        assertEquals(inner.maxValue, inner.value, "the inner scroller did not take its available range")
        assertTrue(outer.value > 0, "the wheel remainder never reached the outer scroller")
    }

    @Test
    fun scrolledOffButtonsDoNotInterceptClicksOnHeaderOrFooterSiblings() {
        val state = ScrollState(initial = 60)
        var headerClicks = 0
        var footerClicks = 0
        var scrolledRowClicks = 0
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp, 200.dp)) {
                Spacer(Modifier.size(100.dp, 40.dp).clickable { headerClicks++ })
                Column(Modifier.size(100.dp, 120.dp).verticalScroll(state)) {
                    repeat(6) {
                        Spacer(Modifier.size(100.dp, 40.dp).clickable { scrolledRowClicks++ })
                    }
                }
                Spacer(Modifier.size(100.dp, 40.dp).clickable { footerClicks++ })
            }
        }
        host.frame(FrameInput(200, 200), content)
        // Row 0 is scrolled 60px upward directly behind the header (y = 0..40); clicking the header
        // must hit the header sibling instead of the invisible clipped row.
        host.frame(FrameInput(200, 200, pointerX = 50, pointerY = 20, pointerDown = true), content)
        host.frame(FrameInput(200, 200, pointerX = 50, pointerY = 20, pointerDown = false), content)
        // Row 5 sits below the scroll viewport behind the footer (y = 160..200); clicking the footer
        // must hit the footer sibling instead of the invisible clipped row.
        host.frame(FrameInput(200, 200, pointerX = 50, pointerY = 180, pointerDown = true), content)
        host.frame(FrameInput(200, 200, pointerX = 50, pointerY = 180, pointerDown = false), content)

        assertEquals(1, headerClicks, "scrolled-off row stole click aimed at header above viewport")
        assertEquals(1, footerClicks, "scrolled-off row stole click aimed at footer below viewport")
        assertEquals(0, scrolledRowClicks, "invisible scrolled-off row must not receive clicks outside viewport")
    }
}
