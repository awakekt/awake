/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.foundation.relocation

import com.awakekt.awake.compose.foundation.ScrollState
import com.awakekt.awake.compose.foundation.horizontalScroll
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.ColumnMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.Spacer
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.imePadding
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.text.BasicTextField
import com.awakekt.awake.compose.foundation.text.TextFieldState
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.focus.FocusRequester
import com.awakekt.awake.compose.ui.focus.focusRequester
import com.awakekt.awake.compose.ui.layout.Layer
import com.awakekt.awake.compose.ui.layout.LayerKind
import com.awakekt.awake.compose.ui.layout.onPlaced
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.EdgeInsets
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.platform.WindowInsets
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.math2d.Rectangle
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BringIntoViewTest {

    @Test
    fun bringIntoViewScrollsVerticalContainerForwardAndBackwardAcrossDensities() {
        for (density in listOf(1f, 2f)) {
            val scroll = ScrollState()
            val bottomReq = BringIntoViewRequester()
            val topReq = BringIntoViewRequester()
            var bottomY = -1
            val host = ComposeHost(density = density)
            val content: context(Composer)
            () -> Unit = {
                Column(Modifier.size(120.dp, 100.dp).verticalScroll(scroll)) {
                    Spacer(Modifier.size(120.dp, 40.dp).bringIntoViewRequester(topReq))
                    Spacer(Modifier.size(120.dp, 200.dp))
                    Spacer(
                        Modifier.size(120.dp, 40.dp)
                            .bringIntoViewRequester(bottomReq)
                            .onPlaced { _, y, _, _ -> bottomY = y },
                    )
                }
            }
            val input = FrameInput(viewportWidth = (200 * density).roundToInt(), viewportHeight = (200 * density).roundToInt())
            host.frame(input, content)
            assertEquals(0, scroll.value)

            bottomReq.bringIntoView()
            assertEquals((180 * density).roundToInt(), scroll.value, "scroll offset at density $density")
            host.frame(input, content)
            assertEquals((60 * density).roundToInt(), bottomY, "bottom item flush with viewport bottom at density $density")

            topReq.bringIntoView()
            assertEquals(0, scroll.value, "scroll offset returned to top at density $density")
        }
    }

    @Test
    fun bringIntoViewIsNoOpWhenChildIsAlreadyVisible() {
        val scroll = ScrollState(initial = 40)
        val req = BringIntoViewRequester()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(120.dp, 100.dp).verticalScroll(scroll)) {
                Spacer(Modifier.size(120.dp, 60.dp))
                Spacer(Modifier.size(120.dp, 40.dp).bringIntoViewRequester(req))
                Spacer(Modifier.size(120.dp, 200.dp))
            }
        }
        host.frame(FrameInput(200, 200), content)
        assertEquals(40, scroll.value)

        req.bringIntoView()
        assertEquals(40, scroll.value, "visible child should not move scroll offset")
    }

    @Test
    fun bringIntoViewSupportsLocalSubRectangle() {
        val scroll = ScrollState()
        val req = BringIntoViewRequester()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(120.dp, 100.dp).verticalScroll(scroll)) {
                Spacer(Modifier.size(120.dp, 300.dp).bringIntoViewRequester(req))
            }
        }
        host.frame(FrameInput(200, 200), content)
        req.bringIntoView(Rectangle(x = 0f, y = 210f, width = 120f, height = 30f))
        assertEquals(140, scroll.value, "sub-rect [210..240] should scroll into [0..100] viewport")
    }

    @Test
    fun bringIntoViewScrollsNestedHorizontalAndVerticalContainers() {
        val outerVertical = ScrollState()
        val innerHorizontal = ScrollState()
        val req = BringIntoViewRequester()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(100.dp, 100.dp).verticalScroll(outerVertical)) {
                Spacer(Modifier.size(100.dp, 160.dp))
                Row(Modifier.size(100.dp, 60.dp).horizontalScroll(innerHorizontal)) {
                    Spacer(Modifier.size(200.dp, 60.dp))
                    Spacer(Modifier.size(50.dp, 60.dp).bringIntoViewRequester(req))
                }
            }
        }
        host.frame(FrameInput(200, 200), content)
        req.bringIntoView()
        assertEquals(150, innerHorizontal.value, "inner horizontal scroll should reveal right child")
        assertEquals(120, outerVertical.value, "outer vertical scroll should reveal bottom row")
    }

    @Test
    fun bringIntoViewHonorsPaddingOutsideScrollModifier() {
        val scroll = ScrollState()
        val req = BringIntoViewRequester()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            // Outer 10dp padding shrinks the vertical viewport from 120px to 100px starting at y=10..110.
            Column(Modifier.size(120.dp, 120.dp).padding(10.dp).verticalScroll(scroll)) {
                Spacer(Modifier.size(100.dp, 150.dp))
                Spacer(Modifier.size(100.dp, 30.dp).bringIntoViewRequester(req))
            }
        }
        host.frame(FrameInput(200, 200), content)
        req.bringIntoView()
        assertEquals(80, scroll.value, "child at [150..180] inside 100px padded viewport requires 80px scroll")
    }

    @Test
    fun bringIntoViewQueuedBeforeFirstPlacementRunsOnFirstFrame() {
        val scroll = ScrollState()
        val req = BringIntoViewRequester()
        req.bringIntoView()
        var placedY = -1
        val host = ComposeHost()
        host.frame(FrameInput(200, 200)) {
            Column(Modifier.size(100.dp, 100.dp).verticalScroll(scroll)) {
                Spacer(Modifier.size(100.dp, 180.dp))
                Spacer(
                    Modifier.size(100.dp, 40.dp)
                        .bringIntoViewRequester(req)
                        .onPlaced { _, y, _, _ -> placedY = y },
                )
            }
        }
        assertEquals(120, scroll.value)
        assertEquals(60, placedY, "same-frame re-placement should place child inside viewport on frame 1")
    }

    @Test
    fun bringIntoViewInsideOverlayLayerDoesNotScrollBackgroundContainer() {
        val backgroundScroll = ScrollState()
        val dialogScroll = ScrollState()
        val req = BringIntoViewRequester()
        val host = ComposeHost()
        val content: context(Composer)
        () -> Unit = {
            Column(Modifier.size(200.dp, 100.dp).verticalScroll(backgroundScroll)) {
                Spacer(Modifier.size(200.dp, 300.dp))
                Layer(kind = LayerKind.Dialog, modal = true, measurePolicy = ColumnMeasurePolicy()) {
                    Column(Modifier.size(160.dp, 100.dp).verticalScroll(dialogScroll)) {
                        Spacer(Modifier.size(160.dp, 180.dp))
                        Spacer(Modifier.size(160.dp, 40.dp).bringIntoViewRequester(req))
                    }
                }
            }
        }
        host.frame(FrameInput(200, 200), content)
        req.bringIntoView()
        assertEquals(120, dialogScroll.value, "dialog scroll container should scroll to reveal target")
        assertEquals(0, backgroundScroll.value, "background scroll container behind modal layer must stay put")
    }

    @Test
    fun focusedBasicTextFieldAutoScrollsIntoViewAndTracksImePaddingShrink() {
        for (density in listOf(1f, 2f)) {
            val scroll = ScrollState()
            val textState = TextFieldState("hero")
            val focusReq = FocusRequester()
            var fieldBottom = -1
            val host = ComposeHost(density = density)
            val widthPx = (300 * density).roundToInt()
            val heightPx = (400 * density).roundToInt()
            val content: context(Composer)
            () -> Unit = {
                Box(Modifier.fillMaxSize().imePadding()) {
                    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                        Spacer(Modifier.size(260.dp, 260.dp))
                        BasicTextField(
                            state = textState,
                            modifier = Modifier
                                .size(260.dp, 40.dp)
                                .focusRequester(focusReq)
                                .onPlaced { _, y, _, h -> fieldBottom = y + h },
                        )
                        Spacer(Modifier.size(260.dp, 200.dp))
                    }
                }
            }

            // Frame 1: unfocused, no keyboard; field sits at 260..300dp inside 400dp viewport.
            host.frame(FrameInput(widthPx, heightPx), content)
            assertEquals(0, scroll.value)

            // Frame 2: focus arrives while field is already visible with >= 8dp margin below.
            focusReq.requestFocus()
            host.frame(FrameInput(widthPx, heightPx), content)
            assertEquals(0, scroll.value)

            // Frame 3: soft keyboard opens (220dp tall), shrinking viewport from 400dp to 180dp.
            // Field at 260..300dp (+ 8dp margin = 308dp) must scroll into the 180dp viewport on this frame.
            host.windowInsets = WindowInsets(EdgeInsets.None, EdgeInsets(bottom = 220f))
            host.frame(FrameInput(widthPx, heightPx), content)
            val expectedScroll = (128 * density).roundToInt()
            assertEquals(expectedScroll, scroll.value, "IME shrink did not scroll focused field at density $density")
            val viewportBottom = (180 * density).roundToInt()
            assertTrue(fieldBottom <= viewportBottom, "focused field bottom $fieldBottom exceeded IME viewport $viewportBottom")

            // Frame 4: user manually scrolls away while field stays focused; focus tracking must not fight it.
            scroll.scrollBy(-(60 * density).roundToInt())
            val afterUserScroll = scroll.value
            host.frame(FrameInput(widthPx, heightPx), content)
            assertEquals(afterUserScroll, scroll.value, "manual user scroll was overridden")

            // Frame 5-6: typing in the focused field brings it back into view.
            host.frame(FrameInput(widthPx, heightPx, typedText = "!"), content)
            host.frame(FrameInput(widthPx, heightPx), content)
            assertEquals(expectedScroll, scroll.value, "typing did not bring focused field back into view")
        }
    }

    @Test
    fun focusedBasicTextFieldScrollsWhenSkippingUnchangedCompositionAndMeasure() {
        val scroll = ScrollState()
        val textState = TextFieldState("")
        val focusReq = FocusRequester()
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
        }
        val content: context(Composer)
        () -> Unit = {
            Box(Modifier.fillMaxSize().imePadding()) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Spacer(Modifier.size(200.dp, 300.dp))
                    BasicTextField(
                        state = textState,
                        modifier = Modifier.size(200.dp, 36.dp).focusRequester(focusReq),
                    )
                    Spacer(Modifier.size(200.dp, 100.dp))
                }
            }
        }
        host.frame(FrameInput(300, 200), content)
        assertEquals(0, scroll.value)

        // Focus field located below the 200dp viewport; should scroll immediately even with skipping enabled.
        focusReq.requestFocus()
        host.frame(FrameInput(300, 200), content)
        assertEquals(144, scroll.value, "field [300..336] + 8dp margin = 344 in 200dp viewport requires 144px scroll")
    }
}
