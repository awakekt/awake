/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui

import com.awakekt.awake.compose.foundation.background
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.ColumnMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.draw.BackdropGlassStyle
import com.awakekt.awake.compose.ui.draw.BackdropSourceState
import com.awakekt.awake.compose.ui.draw.backdropEffect
import com.awakekt.awake.compose.ui.draw.backdropSource
import com.awakekt.awake.compose.ui.draw.clip
import com.awakekt.awake.compose.ui.draw.drawBehind
import com.awakekt.awake.compose.ui.draw.drawWithContent
import com.awakekt.awake.compose.ui.draw.dropShadow
import com.awakekt.awake.compose.ui.draw.zIndex
import com.awakekt.awake.compose.ui.graphics.Brush
import com.awakekt.awake.compose.ui.graphics.CircleShape
import com.awakekt.awake.compose.ui.graphics.Painter
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.Shape
import com.awakekt.awake.compose.ui.graphics.ShapeOutline
import com.awakekt.awake.compose.ui.graphics.drawscope.withTranslationAndAlpha
import com.awakekt.awake.compose.ui.graphics.shadow.Shadow
import com.awakekt.awake.compose.ui.layout.Layer
import com.awakekt.awake.compose.ui.layout.LayerKind
import com.awakekt.awake.compose.ui.layout.Layout
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.platform.LocalDensity
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.LayoutDirection
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.math2d.Rectangle
import com.awakekt.awake.core.math2d.Size2D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ShapeCacheAndLayerPaintTest {

    private class MutableRadiusShape(var radiusPx: Float) : Shape {
        var calls: Int = 0
        override fun createOutline(size: Size2D, density: Float, layoutDirection: LayoutDirection): ShapeOutline {
            calls++
            return ShapeOutline.Rounded(Rectangle(0f, 0f, size.width, size.height), radiusPx * density)
        }
    }

    @Test
    fun dropShadowNodeInvalidatesCachedOutlineAndShadowWhenInputsChange() {
        val root = LayoutNode(ColumnMeasurePolicy())
        val painter = Painter()
        var density = 1f
        var shape: Shape = RoundedCornerShape(4.dp)
        var shadow = Shadow(radius = 3.dp, color = Color.Black, alpha = 0.6f)

        fun render(): List<UiDrawPrimitive> {
            root.density = density
            composeInto(root) {
                CompositionLocalProvider(LocalDensity provides density) {
                    Box(Modifier.size(40.dp).dropShadow(shape, shadow))
                }
            }
            root.layoutTree(Constraints.of(0, 200, 0, 200))
            return painter.paint(root).toList()
        }

        val first = assertIs<UiDrawPrimitive.ShadowQuad>(render().single())
        assertEquals(4f, first.radius)
        assertEquals(0.6f, first.color.a)

        val second = assertIs<UiDrawPrimitive.ShadowQuad>(render().single())
        assertSame(first.color, second.color, "unchanged shadow should reuse cached dimmed color")

        shape = RoundedCornerShape(10.dp)
        val updatedShape = assertIs<UiDrawPrimitive.ShadowQuad>(render().single())
        assertEquals(10f, updatedShape.radius)

        density = 2f
        val updatedDensity = assertIs<UiDrawPrimitive.ShadowQuad>(render().single())
        assertEquals(20f, updatedDensity.radius)

        shadow = Shadow(
            radius = 3.dp,
            alpha = 0.5f,
            brush = Brush.horizontal(Color(1f, 0f, 0f, 1f), Color(0f, 0f, 1f, 1f)),
        )
        val updatedBrush = assertIs<UiDrawPrimitive.ShadowQuad>(render().single())
        assertEquals(0.5f, assertNotNull(updatedBrush.gradient).topLeft.a)

        val stateful = MutableRadiusShape(radiusPx = 3f)
        shape = stateful
        shadow = Shadow(radius = 2.dp, color = Color.Black, alpha = 1f)
        assertEquals(6f, assertIs<UiDrawPrimitive.ShadowQuad>(render().single()).radius)
        stateful.radiusPx = 7f
        assertEquals(14f, assertIs<UiDrawPrimitive.ShadowQuad>(render().single()).radius)
        assertEquals(2, stateful.calls, "custom shapes must not be cached across frames")

        root.dispose()
    }

    @Test
    fun shapeClipNodeCachesRoundedPathAndInvalidatesOnShapeSizeOrDensityChange() {
        val root = LayoutNode(ColumnMeasurePolicy())
        val painter = Painter()
        var density = 1f
        var shape: Shape = RoundedCornerShape(6.dp)
        var boxSize = 40.dp

        fun renderClip(): UiDrawPrimitive.ClipPathPush {
            root.density = density
            composeInto(root) {
                CompositionLocalProvider(LocalDensity provides density) {
                    Box(Modifier.size(boxSize).clip(shape)) {
                        Box(Modifier.size(10.dp).background(RED))
                    }
                }
            }
            root.layoutTree(Constraints.of(0, 200, 0, 200))
            return painter.paint(root).filterIsInstance<UiDrawPrimitive.ClipPathPush>().single()
        }

        val first = renderClip()
        val second = renderClip()
        assertEquals(first.path, second.path)
        assertEquals(Rectangle(6f, 6f, 28f, 28f), first.safeInteriorRect)
        assertEquals(first.safeInteriorRect, second.safeInteriorRect)

        boxSize = 60.dp
        val resized = renderClip()
        assertEquals(Rectangle(6f, 6f, 48f, 48f), resized.safeInteriorRect)

        density = 2f
        val scaled = renderClip()
        assertEquals(Rectangle(12f, 12f, 96f, 96f), scaled.safeInteriorRect)

        shape = CircleShape
        val circular = renderClip()
        assertNull(circular.safeInteriorRect)
        assertNotEquals(scaled.path, circular.path)

        val stateful = MutableRadiusShape(radiusPx = 4f)
        shape = stateful
        val custom1 = renderClip()
        assertEquals(Rectangle(8f, 8f, 104f, 104f), custom1.safeInteriorRect)
        stateful.radiusPx = 9f
        val custom2 = renderClip()
        assertEquals(Rectangle(18f, 18f, 84f, 84f), custom2.safeInteriorRect)
        assertEquals(2, stateful.calls)

        root.dispose()
    }

    @Test
    fun backdropEffectNodeCachesImmutableShapesAndSkipsInactiveWithoutFallback() {
        val root = LayoutNode(ColumnMeasurePolicy())
        val painter = Painter()
        val source = BackdropSourceState(enabled = true)
        var shape: Shape = RoundedCornerShape(6.dp)
        var style = BackdropGlassStyle.Thin

        fun renderBlurs(): List<UiDrawPrimitive.BackdropBlur> {
            composeInto(root) {
                Box(Modifier.size(80.dp).backdropSource(source))
                Box(Modifier.size(40.dp).backdropEffect(source, style, shape))
            }
            root.layoutTree(Constraints.of(0, 200, 0, 200))
            return painter.paint(root).filterIsInstance<UiDrawPrimitive.BackdropBlur>()
        }

        assertEquals(6f, renderBlurs().single().cornerRadius)
        shape = RoundedCornerShape(12.dp)
        assertEquals(12f, renderBlurs().single().cornerRadius)

        shape = RoundedCornerShape(topStart = 8.dp, bottomEnd = 4.dp)
        assertNotNull(renderBlurs().single().path)

        val stateful = MutableRadiusShape(radiusPx = 5f)
        shape = stateful
        source.enabled = false
        style = BackdropGlassStyle.Thin.copy(fallback = null)
        assertTrue(renderBlurs().isEmpty())
        assertEquals(0, stateful.calls, "disabled backdrop without fallback should skip createOutline")

        root.dispose()
    }

    @Test
    fun painterFastExitsPaintLayersWhenTreeHasNoOverlays() {
        val root = LayoutNode(ColumnMeasurePolicy())
        val painter = Painter()
        composeInto(root) {
            Box(Modifier.size(80.dp).background(RED)) {
                Box(Modifier.size(20.dp).background(BLUE))
            }
        }
        root.layoutTree(Constraints.of(0, 200, 0, 200))

        assertEquals(0, root.subtreeLayerCount, "overlay-free tree must report zero subtree layers")
        assertEquals(listOf(RED, BLUE), painter.paint(root).quadColors())
        assertEquals(listOf(RED, BLUE), painter.paint(root).quadColors())
        root.dispose()
    }

    @Test
    fun painterSinglePassPaintLayersPreservesKindNestedDeclarationAndSkippedContentOrder() {
        val root = LayoutNode(PASSTHROUGH)
        val painter = Painter()
        composeInto(root) {
            // Reordered by zIndex in base tree, yet layers of the same kind still follow declaration order.
            painted(Modifier.zIndex(2f).size(20.dp).background(RED)) {
                Layer(LayerKind.Popup, modifier = Modifier.size(6.dp).background(POPUP_A), measurePolicy = PASSTHROUGH)
            }
            painted(Modifier.zIndex(1f).size(20.dp).background(GREEN)) {
                Layer(LayerKind.Toast, modifier = Modifier.size(6.dp).background(TOAST_A), measurePolicy = PASSTHROUGH)
                Layer(LayerKind.Dialog, modifier = Modifier.size(10.dp).background(DIALOG_A), measurePolicy = PASSTHROUGH) {
                    painted(Modifier.size(8.dp)) {
                        Layer(LayerKind.Popup, modifier = Modifier.size(4.dp).background(POPUP_B), measurePolicy = PASSTHROUGH)
                        Layer(LayerKind.Dialog, modifier = Modifier.size(4.dp).background(DIALOG_B), measurePolicy = PASSTHROUGH)
                    }
                }
                Layer(LayerKind.Tooltip, modifier = Modifier.size(6.dp).background(TOOLTIP_A), measurePolicy = PASSTHROUGH)
            }
            // A DrawModifierNode that skips drawContent() still has its descendant layer painted.
            painted(Modifier.size(20.dp).drawWithContent { }) {
                Layer(LayerKind.Toast, modifier = Modifier.size(4.dp).background(TOAST_B), measurePolicy = PASSTHROUGH)
            }
        }
        root.layoutTree(Constraints.of(0, 200, 0, 200))

        val colors = painter.paint(root).quadColors()

        assertEquals(7, root.subtreeLayerCount)
        assertEquals(
            listOf(GREEN, RED, POPUP_A, POPUP_B, DIALOG_A, DIALOG_B, TOOLTIP_A, TOAST_A, TOAST_B),
            colors,
        )
        root.dispose()
        assertEquals(0, root.subtreeLayerCount)
    }

    @Test
    fun painterRetainedDrawReplayPreservesOverlayFastExitAndOverlayPainting() {
        val root = LayoutNode(PASSTHROUGH)
        val painter = Painter()
        var showPopup = false

        fun composeAndLayout() {
            composeInto(root) {
                painted(Modifier.size(40.dp).background(RED)) {
                    if (showPopup) {
                        Layer(LayerKind.Popup, modifier = Modifier.size(10.dp).background(BLUE), measurePolicy = PASSTHROUGH)
                    }
                }
            }
            root.layoutTree(Constraints.of(0, 200, 0, 200))
        }

        // Overlay-free retained frame + replay: 0 subtree layers on both.
        composeAndLayout()
        assertEquals(0, root.subtreeLayerCount)
        assertEquals(listOf(RED), painter.paintOutput(root, retain = true, reuse = false).primitives.quadColors())
        assertEquals(listOf(RED), painter.paintOutput(root, retain = true, reuse = true).primitives.quadColors())
        assertTrue(painter.retainedDraws > 0)

        // Adding a popup updates subtreeLayerCount and paints on both fresh and replayed frames.
        showPopup = true
        composeAndLayout()
        assertEquals(1, root.subtreeLayerCount)
        assertEquals(listOf(RED, BLUE), painter.paintOutput(root, retain = true, reuse = false).primitives.quadColors())
        assertEquals(listOf(RED, BLUE), painter.paintOutput(root, retain = true, reuse = true).primitives.quadColors())

        // Removing the popup returns subtreeLayerCount to 0.
        showPopup = false
        composeAndLayout()
        assertEquals(0, root.subtreeLayerCount)
        assertEquals(listOf(RED), painter.paintOutput(root, retain = true, reuse = false).primitives.quadColors())
        root.dispose()
    }

    @Test
    fun nodeChildrenMaintainsSubtreeLayerCountAcrossAttachReplaceAndDetach() {
        val root = LayoutNode(PASSTHROUGH)
        val branch = LayoutNode(PASSTHROUGH)
        val popup = LayoutNode(PASSTHROUGH)
        val nested = LayoutNode(PASSTHROUGH)
        popup.layers.add(nested)
        branch.layers.add(popup)
        assertEquals(2, branch.subtreeLayerCount)

        root.children.add(branch)
        assertEquals(2, root.subtreeLayerCount)

        val sibling = LayoutNode(PASSTHROUGH)
        root.children.setFrom(listOf(sibling))
        assertEquals(0, root.subtreeLayerCount)
        assertEquals(2, branch.subtreeLayerCount, "setFrom detaches without disposing branch")

        root.children.insertAt(0, branch)
        assertEquals(2, root.subtreeLayerCount)

        root.children.clearWithoutDispose()
        assertEquals(0, root.subtreeLayerCount)
        assertEquals(2, branch.subtreeLayerCount)

        root.children.add(branch)
        root.children.truncateFrom(0)
        assertEquals(0, root.subtreeLayerCount)
        assertEquals(0, branch.subtreeLayerCount)
    }

    @Test
    fun withTranslationAndAlphaComposesAndRestoresOnNormalAndThrowingBlocks() {
        val root = LayoutNode(ColumnMeasurePolicy())
        val painter = Painter()
        var shouldThrow = false

        fun render(): List<UiDrawPrimitive.Quad> {
            composeInto(root) {
                Box(
                    Modifier.size(40.dp).drawBehind {
                        withTranslationAndAlpha(3f, 5f, 0.5f) {
                            drawRect(x = 1f, y = 2f, width = 10f, height = 10f, color = RED)
                            if (shouldThrow) error("expected")
                        }
                        drawRect(x = 0f, y = 0f, width = 4f, height = 4f, color = BLUE)
                    },
                )
            }
            root.layoutTree(Constraints.of(0, 100, 0, 100))
            return painter.paint(root).filterIsInstance<UiDrawPrimitive.Quad>()
        }

        val quads = render()
        assertEquals(2, quads.size)
        assertEquals(4f, quads[0].x)
        assertEquals(7f, quads[0].y)
        assertEquals(0.5f, quads[0].color.a, 1e-4f)
        assertEquals(0f, quads[1].x)
        assertEquals(0f, quads[1].y)
        assertEquals(1f, quads[1].color.a, 1e-4f)

        shouldThrow = true
        assertFailsWith<IllegalStateException> { render() }
        shouldThrow = false
        val recovered = render()
        assertEquals(0.5f, recovered[0].color.a, 1e-4f)
        assertEquals(1f, recovered[1].color.a, 1e-4f)
        root.dispose()
    }

    private fun List<UiDrawPrimitive>.quadColors(): List<Color> =
        filterIsInstance<UiDrawPrimitive.Quad>().map { it.color }

    context(_: Composer)
    private fun painted(
        modifier: Modifier,
        content: (
            context(Composer)
            () -> Unit
        )? = null,
    ) = Layout(PaintedNodeType, modifier = modifier, measurePolicy = PASSTHROUGH, content = content)

    private object PaintedNodeType

    private companion object {
        val RED = Color(1f, 0f, 0f, 1f)
        val GREEN = Color(0f, 1f, 0f, 1f)
        val BLUE = Color(0f, 0f, 1f, 1f)
        val POPUP_A = Color(0.1f, 0.2f, 0.3f, 1f)
        val POPUP_B = Color(0.2f, 0.3f, 0.4f, 1f)
        val DIALOG_A = Color(0.3f, 0.4f, 0.5f, 1f)
        val DIALOG_B = Color(0.4f, 0.5f, 0.6f, 1f)
        val TOOLTIP_A = Color(0.5f, 0.6f, 0.7f, 1f)
        val TOAST_A = Color(0.6f, 0.7f, 0.8f, 1f)
        val TOAST_B = Color(0.7f, 0.8f, 0.9f, 1f)

        val PASSTHROUGH = MeasurePolicy { measurables, constraints ->
            val placeables = measurables.map { it.measure(constraints) }
            val w = placeables.maxOfOrNull { it.width } ?: constraints.minWidth
            val h = placeables.maxOfOrNull { it.height } ?: constraints.minHeight
            layout(constraints.constrainWidth(w), constraints.constrainHeight(h)) {
                placeables.forEach { it.placeAt(0, 0) }
            }
        }
    }
}
