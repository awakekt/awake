/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.platform.EdgeInsets
import com.awakekt.awake.compose.ui.platform.WindowInsets
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WindowSizeClassTest {
    @Test
    fun breakpointsClassifyPhoneTabletAndDesktopViewports() {
        val portraitPhone = WindowSize.fromPixels(widthPx = 780, heightPx = 1688, density = 2f)
        assertEquals(390.dp, portraitPhone.width)
        assertEquals(844.dp, portraitPhone.height)
        assertEquals(WindowSizeClass.Compact, portraitPhone.widthSizeClass)
        assertEquals(WindowSizeClass.Medium, portraitPhone.heightSizeClass)
        assertEquals(WindowSizeClass.Compact, portraitPhone.sizeClass)
        assertTrue(portraitPhone.isCompact)
        assertFalse(portraitPhone.isLandscape)
        assertFalse(portraitPhone.supportsTwoPane)

        val landscapePhone = WindowSize(width = 844.dp, height = 390.dp)
        assertEquals(WindowSizeClass.Expanded, landscapePhone.widthSizeClass)
        assertEquals(WindowSizeClass.Compact, landscapePhone.heightSizeClass)
        assertEquals(WindowSizeClass.Compact, landscapePhone.sizeClass)
        assertTrue(landscapePhone.isLandscape)
        assertTrue(landscapePhone.supportsTwoPane)

        val smallTablet = WindowSize(width = 768.dp, height = 600.dp)
        assertEquals(WindowSizeClass.Medium, smallTablet.widthSizeClass)
        assertEquals(WindowSizeClass.Medium, smallTablet.heightSizeClass)
        assertEquals(WindowSizeClass.Medium, smallTablet.sizeClass)
        assertTrue(smallTablet.isMedium)
        assertTrue(smallTablet.supportsTwoPane)

        val desktop = WindowSize(width = 1280.dp, height = 720.dp)
        assertEquals(WindowSizeClass.Expanded, desktop.widthSizeClass)
        assertEquals(WindowSizeClass.Medium, desktop.heightSizeClass)
        assertEquals(WindowSizeClass.Expanded, desktop.sizeClass)
        assertTrue(desktop.isExpanded)

        val tallMonitor = WindowSize(width = 1440.dp, height = 960.dp)
        assertEquals(WindowSizeClass.Expanded, tallMonitor.heightSizeClass)
    }

    @Test
    fun windowSizeBoxMeasuresRoomAndInheritsUnboundedAxisFromOuterLocal() {
        val root = LayoutNode(
            MeasurePolicy { measurables, constraints ->
                val placed = measurables.map { it.measure(constraints) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placed.forEach { it.placeAt(0, 0) }
                }
            },
        )
        var measured = WindowSize.Unmeasured
        val content: context(Composer)
        () -> Unit = {
            CompositionLocalProvider(LocalWindowSize provides WindowSize(1024.dp, 768.dp)) {
                Box(Modifier) {
                    WindowSizeBox(Modifier.size(width = 500.dp, height = 400.dp)) {
                        measured = LocalWindowSize.current
                    }
                }
            }
        }
        composeInto(root, content)
        root.layoutTree(Constraints.of(0, 1024, 0, 768))

        assertEquals(WindowSize(500.dp, 400.dp), measured)
        assertTrue(measured.isCompact)

        // Unbounded height inherits outer height (768.dp) while adopting bounded width (500.dp).
        val unboundedRoot = LayoutNode(
            MeasurePolicy { measurables, constraints ->
                val childConstraints = Constraints.of(
                    minWidth = 0,
                    maxWidth = constraints.maxWidth,
                    minHeight = 0,
                    maxHeight = Constraints.Infinity,
                )
                val placed = measurables.map { it.measure(childConstraints) }
                layout(constraints.maxWidth, 400) {
                    placed.forEach { it.placeAt(0, 0) }
                }
            },
        )
        var inherited = WindowSize.Unmeasured
        val unboundedContent: context(Composer)
        () -> Unit = {
            CompositionLocalProvider(LocalWindowSize provides WindowSize(1024.dp, 768.dp)) {
                WindowSizeBox(Modifier) {
                    inherited = LocalWindowSize.current
                    Box(Modifier.size(100.dp)) {}
                }
            }
        }
        composeInto(unboundedRoot, unboundedContent)
        unboundedRoot.layoutTree(Constraints.fixed(640, 400))

        assertEquals(WindowSize(640.dp, 768.dp), inherited)
        assertTrue(inherited.isMedium)
    }

    @Test
    fun stableHudScaleHeightIgnoresTouchKeyboardShrinkAndResetsOnWidthChange() {
        val tracker = StableHudScaleHeight()

        // Initial touch viewport.
        assertEquals(844f, tracker.resolve(widthPx = 390f, heightPx = 844f, isTouch = true))

        // Virtual keyboard or browser bar shrinks height at the same width -> keep tallest.
        assertEquals(844f, tracker.resolve(widthPx = 390f, heightPx = 520f, isTouch = true))

        // Browser address bar hides and viewport grows -> adopt new tallest.
        assertEquals(880f, tracker.resolve(widthPx = 390f, heightPx = 880f, isTouch = true))
        assertEquals(880f, tracker.resolve(widthPx = 390f, heightPx = 560f, isTouch = true))

        // Device rotates (width changes) -> reset to new orientation height.
        assertEquals(390f, tracker.resolve(widthPx = 880f, heightPx = 390f, isTouch = true))
        assertEquals(390f, tracker.resolve(widthPx = 880f, heightPx = 220f, isTouch = true))

        // Desktop (isTouch = false) always returns live height without latching.
        assertEquals(500f, tracker.resolve(widthPx = 1280f, heightPx = 500f, isTouch = false))
        assertEquals(400f, tracker.resolve(widthPx = 1280f, heightPx = 400f, isTouch = false))

        // Reset clears remembered dimensions.
        tracker.reset()
        assertEquals(600f, tracker.resolve(widthPx = 390f, heightPx = 600f, isTouch = true))
    }

    @Test
    fun windowInsetsScaledByConvertsHostDpToHudUnits() {
        val none = WindowInsets.None
        assertSame(none, none.scaledBy(2f))

        val insets = WindowInsets(
            systemBars = EdgeInsets(left = 10f, top = 24f, right = 10f, bottom = 16f),
            ime = EdgeInsets(bottom = 280f),
        )
        assertSame(insets, insets.scaledBy(1f))

        val scaled = insets.scaledBy(0.5f)
        assertEquals(EdgeInsets(left = 5f, top = 12f, right = 5f, bottom = 8f), scaled.systemBars)
        assertEquals(EdgeInsets(left = 0f, top = 0f, right = 0f, bottom = 140f), scaled.ime)
    }
}
