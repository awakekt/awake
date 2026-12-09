/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.ui

import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.ColumnMeasurePolicy
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.ui.draw.BackdropGlassStyle
import com.awakekt.awake.compose.ui.draw.BackdropSourceState
import com.awakekt.awake.compose.ui.draw.backdropEffect
import com.awakekt.awake.compose.ui.draw.clip
import com.awakekt.awake.compose.ui.draw.dropShadow
import com.awakekt.awake.compose.ui.graphics.CircleShape
import com.awakekt.awake.compose.ui.graphics.Painter
import com.awakekt.awake.compose.ui.graphics.RectangleShape
import com.awakekt.awake.compose.ui.graphics.RoundedCornerShape
import com.awakekt.awake.compose.ui.graphics.ShapeOutlineCache
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.graphics.drawscope.PaintScope
import com.awakekt.awake.compose.ui.graphics.drawscope.withTranslationAndAlpha
import com.awakekt.awake.compose.ui.graphics.shadow.Shadow
import com.awakekt.awake.compose.ui.layout.composeInto
import com.awakekt.awake.compose.ui.layout.layoutTree
import com.awakekt.awake.compose.ui.node.DrawModifierNode
import com.awakekt.awake.compose.ui.node.LayoutNode
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.compose.ui.unit.LayoutDirection
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.GlyphDecoration
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * Gates per-frame allocations inside [Painter]'s `DrawModifierNode` chain walk and [PaintScope]'s
 * decorated glyph painting (#1742, #1512).
 */
class PaintAllocationTest {
    private class NoOpDrawNode :
        Modifier.Node(),
        DrawModifierNode {
        override fun DrawScope.draw(drawContent: () -> Unit) {
            drawContent()
        }
    }

    private object NoOpDrawElement : ModifierNodeElement<NoOpDrawNode>() {
        override fun create(): NoOpDrawNode = NoOpDrawNode()
        override fun update(node: NoOpDrawNode) = Unit
        override fun toString(): String = "noOpDraw()"
    }

    @Test
    fun paintingDrawModifierChainsAllocatesNothingPerNode() {
        val painter = Painter()
        val root = LayoutNode(ColumnMeasurePolicy())
        val chain = NoOpDrawElement then NoOpDrawElement then NoOpDrawElement
        composeInto(root) {
            Box {
                repeat(NODES) { Box(chain) }
            }
        }
        root.layoutTree(Constraints.fixed(WIDTH, HEIGHT))

        repeat(WARMUP) { painter.paint(root) }
        val reading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { painter.paint(root) }
        }
        // Only the single PaintResult wrapper per frame (~24 B) may allocate; a per-link lambda
        // across 600 links allocates ~14,424 B/frame.
        assertAllocatesAtMost(reading, CHAIN_WALK_CEILING, "Painter draw-modifier chain walk over ${NODES * 3} links")
    }

    @Test
    fun clippedDecoratedGlyphAllocatesNothing() {
        val scope = PaintScope()
        val node = LayoutNode(ColumnMeasurePolicy()).also { it.layoutTree(Constraints.fixed(100, 100)) }
        val font = UiFonts.default()
        val decoration = sampleDecoration()

        fun paintClippedOut() {
            scope.reset()
            scope.enter(node)
            scope.clipped(0f) {
                scope.withAlpha(0.5f) {
                    scope.withScale(1.5f, 1.5f) {
                        repeat(64) { i ->
                            scope.drawDecoratedGlyph(
                                x = 500f + i * 10f,
                                y = 500f,
                                width = 12f,
                                height = 16f,
                                u0 = 0f,
                                v0 = 0f,
                                u1 = 0.1f,
                                v1 = 0.1f,
                                color = Color.Transparent,
                                font = font,
                                page = 0,
                                decoration = decoration,
                            )
                        }
                    }
                }
            }
        }

        // Clipped primitives still push/pop one ClipPush + ClipPop inside `clipped`; isolate the glyph loop itself.
        scope.reset()
        scope.enter(node)
        scope.clipped(0f) {
            scope.withAlpha(0.5f) {
                scope.withScale(1.5f, 1.5f) {
                    repeat(WARMUP) {
                        scope.drawDecoratedGlyph(
                            x = 500f,
                            y = 500f,
                            width = 12f,
                            height = 16f,
                            u0 = 0f,
                            v0 = 0f,
                            u1 = 0.1f,
                            v1 = 0.1f,
                            color = Color.Transparent,
                            font = font,
                            page = 0,
                            decoration = decoration,
                        )
                    }
                    val reading = readAllocation(unitsPerWindow = FRAMES) {
                        repeat(FRAMES) {
                            scope.drawDecoratedGlyph(
                                x = 500f,
                                y = 500f,
                                width = 12f,
                                height = 16f,
                                u0 = 0f,
                                v0 = 0f,
                                u1 = 0.1f,
                                v1 = 0.1f,
                                color = Color.Transparent,
                                font = font,
                                page = 0,
                                decoration = decoration,
                            )
                        }
                    }
                    assertAllocatesNothing(reading, "clipped-out drawDecoratedGlyph under scale and alpha")
                }
            }
        }
        paintClippedOut()
        assertEquals(2, scope.primitives().size, "only ClipPush and ClipPop should be emitted")
    }

    @Test
    fun decoratedGlyphCacheReusesScaledAndDimmedDecorationAndEvictsUnusedEntries() {
        val scope = PaintScope()
        val node = LayoutNode(ColumnMeasurePolicy()).also { it.layoutTree(Constraints.fixed(WIDTH, HEIGHT)) }
        val font = UiFonts.default()
        val decoration = sampleDecoration()

        fun paintOneFrame(drawGlyph: Boolean): UiDrawPrimitive.Glyph? {
            scope.reset()
            scope.enter(node)
            if (drawGlyph) {
                scope.withAlpha(0.5f) {
                    scope.withScale(1.5f, 1.5f) {
                        scope.drawDecoratedGlyph(
                            x = 20f,
                            y = 20f,
                            width = 12f,
                            height = 16f,
                            u0 = 0f,
                            v0 = 0f,
                            u1 = 0.1f,
                            v1 = 0.1f,
                            color = Color.Transparent,
                            font = font,
                            page = 0,
                            decoration = decoration,
                        )
                    }
                }
            }
            return scope.primitives().firstOrNull() as? UiDrawPrimitive.Glyph
        }

        val frame1 = assertNotNull(paintOneFrame(drawGlyph = true))
        val frame2 = assertNotNull(paintOneFrame(drawGlyph = true))
        assertSame(Color.Transparent, frame1.color, "transparent fill must not allocate a dimmed Color copy")
        assertSame(frame1.decoration, frame2.decoration, "second frame with same scale and alpha reuses cached decoration")
        assertEquals(decoration.outlineWidth * 1.5f, assertNotNull(frame1.decoration).outlineWidth)
        assertEquals(decoration.outlineColor.a * 0.5f, assertNotNull(frame1.decoration).outlineColor.a)

        // Two frames without drawing this glyph evict it so disposed labels do not pin cache entries.
        paintOneFrame(drawGlyph = false)
        paintOneFrame(drawGlyph = false)
        val frameAfterEviction = assertNotNull(paintOneFrame(drawGlyph = true))
        assertNotSame(frame1.decoration, frameAfterEviction.decoration, "unused cache entry should be evicted after idle frame")
    }

    @Test
    fun dimmedColorCacheReusesDimmedColorAcrossDrawsAndEvictsUnusedEntries() {
        val scope = PaintScope()
        val node = LayoutNode(ColumnMeasurePolicy()).also { it.layoutTree(Constraints.fixed(WIDTH, HEIGHT)) }
        val ink = Color(0.9f, 0.7f, 0.3f, 0.8f)

        fun paintTwoQuads(draw: Boolean): Pair<Color, Color>? {
            scope.reset()
            scope.enter(node)
            if (draw) {
                scope.withAlpha(0.5f) {
                    scope.drawRect(0f, 0f, 10f, 10f, ink)
                    scope.drawRect(20f, 0f, 10f, 10f, ink)
                }
            }
            val prims = scope.primitives()
            if (prims.size < 2) return null
            return (prims[0] as UiDrawPrimitive.Quad).color to (prims[1] as UiDrawPrimitive.Quad).color
        }

        val frame1 = assertNotNull(paintTwoQuads(draw = true))
        assertSame(frame1.first, frame1.second, "repeated dimmed quads in one frame share one cached Color")
        assertEquals(0.4f, frame1.first.a, 1e-5f)

        val frame2 = assertNotNull(paintTwoQuads(draw = true))
        assertSame(frame1.first, frame2.first, "steady-state frames reuse the cached dimmed Color")

        paintTwoQuads(draw = false)
        paintTwoQuads(draw = false)
        val afterEviction = assertNotNull(paintTwoQuads(draw = true))
        assertNotSame(frame1.first, afterEviction.first, "unused dimmed Color entry should be evicted after idle frames")
    }

    @Test
    fun shapeOutlineCacheAllocatesNothingOnSteadyStateHits() {
        val cache = ShapeOutlineCache()
        val rounded = RoundedCornerShape(8.dp)
        cache.outline(rounded, 120, 40, 1f, LayoutDirection.Ltr)
        repeat(WARMUP) { cache.outline(rounded, 120, 40, 1f, LayoutDirection.Ltr) }
        val roundedReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { cache.outline(rounded, 120, 40, 1f, LayoutDirection.Ltr) }
        }
        assertAllocatesNothing(roundedReading, "ShapeOutlineCache rounded hit")

        cache.outline(CircleShape, 40, 40, 2f, LayoutDirection.Ltr)
        repeat(WARMUP) { cache.outline(CircleShape, 40, 40, 2f, LayoutDirection.Ltr) }
        val circleReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { cache.outline(CircleShape, 40, 40, 2f, LayoutDirection.Ltr) }
        }
        assertAllocatesNothing(circleReading, "ShapeOutlineCache CircleShape hit")

        cache.outline(RectangleShape, 120, 40, 1f, LayoutDirection.Ltr)
        repeat(WARMUP) { cache.outline(RectangleShape, 120, 40, 1f, LayoutDirection.Ltr) }
        val rectReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { cache.outline(RectangleShape, 120, 40, 1f, LayoutDirection.Ltr) }
        }
        assertAllocatesNothing(rectReading, "ShapeOutlineCache RectangleShape hit")

        cache.clear()
    }

    @Test
    fun dropShadowShapeClipAndBackdropNodesCacheOutlinesAcrossSteadyFrames() {
        val painter = Painter()
        val root = LayoutNode(ColumnMeasurePolicy())
        val shadow = Shadow(radius = 4.dp, color = Color.Black, alpha = 0.6f)
        val dropShadowModifier = Modifier.size(40.dp).dropShadow(RoundedCornerShape(6.dp), shadow)
        composeInto(root) {
            Box {
                repeat(SHAPE_NODES) { Box(dropShadowModifier) }
            }
        }
        root.layoutTree(Constraints.fixed(WIDTH, HEIGHT))
        repeat(WARMUP) { painter.paint(root) }
        val dropShadowReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { painter.paint(root) }
        }
        println("PaintAllocationTest (DropShadowNode x$SHAPE_NODES): ${dropShadowReading.perUnit} B/frame")
        // Only one ShadowQuad (~64-80 B) per node plus PaintOutput wrapper; uncached createOutline +
        // Color.withAlpha + Float boxing adds >110 B/node (~7 KB+).
        assertAllocatesAtMost(dropShadowReading, DROP_SHADOW_CEILING, "DropShadowNode steady-state x$SHAPE_NODES")
        assertEquals(0, root.subtreeLayerCount, "overlay-free DropShadow tree must report zero subtree layers")

        val clipRoot = LayoutNode(ColumnMeasurePolicy())
        val clipModifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
        composeInto(clipRoot) {
            Box {
                repeat(CLIP_NODES) { Box(clipModifier) }
            }
        }
        clipRoot.layoutTree(Constraints.fixed(WIDTH, HEIGHT))
        repeat(WARMUP) { painter.paint(clipRoot) }
        val clipReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { painter.paint(clipRoot) }
        }
        println("PaintAllocationTest (ShapeClipNode x$CLIP_NODES): ${clipReading.perUnit} B/frame")
        // Cached RoundedRectangle.toPath skips trig + PathBuilder per node; remaining cost is
        // PaintScope's placed path transform + ClipPathPush/ClipPop.
        assertAllocatesAtMost(clipReading, SHAPE_CLIP_CEILING, "ShapeClipNode steady-state x$CLIP_NODES")
        assertEquals(0, clipRoot.subtreeLayerCount, "overlay-free clip tree must report zero subtree layers")

        val source = BackdropSourceState(enabled = true)
        val backdropRoot = LayoutNode(ColumnMeasurePolicy())
        val backdropModifier = Modifier.size(40.dp).backdropEffect(source, BackdropGlassStyle.Regular, RoundedCornerShape(8.dp))
        composeInto(backdropRoot) {
            Box {
                repeat(SHAPE_NODES) { Box(backdropModifier) }
            }
        }
        backdropRoot.layoutTree(Constraints.fixed(WIDTH, HEIGHT))
        repeat(WARMUP) { painter.paint(backdropRoot) }
        val backdropReading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) { painter.paint(backdropRoot) }
        }
        println("PaintAllocationTest (BackdropEffectNode x$SHAPE_NODES): ${backdropReading.perUnit} B/frame")
        assertAllocatesAtMost(backdropReading, BACKDROP_CEILING, "BackdropEffectNode steady-state x$SHAPE_NODES")
        assertEquals(0, backdropRoot.subtreeLayerCount, "overlay-free backdrop tree must report zero subtree layers")

        root.dispose()
        clipRoot.dispose()
        backdropRoot.dispose()
    }

    @Test
    fun withTranslationAndAlphaAllocatesNothingOnPaintScope() {
        val scope = PaintScope()
        val drawScope: DrawScope = scope
        val inner: () -> Unit = {}
        repeat(WARMUP) {
            scope.reset()
            drawScope.withTranslationAndAlpha(1.5f, 2.5f, 0.5f, inner)
        }
        val reading = readAllocation(unitsPerWindow = FRAMES) {
            repeat(FRAMES) {
                scope.reset()
                drawScope.withTranslationAndAlpha(1.5f, 2.5f, 0.5f, inner)
            }
        }
        assertAllocatesNothing(reading, "DrawScope.withTranslationAndAlpha on PaintScope")
    }

    private fun sampleDecoration(): GlyphDecoration = GlyphDecoration(
        fieldOffsetX = -2f,
        fieldOffsetY = -2f,
        fieldW = 16f,
        fieldH = 20f,
        fieldU0 = 0f,
        fieldV0 = 0f,
        fieldU1 = 0.2f,
        fieldV1 = 0.2f,
        outlineColor = Color(0f, 0f, 0f, 1f),
        outlineWidth = 1.5f,
        shadowColor = Color(0f, 0f, 0f, 0.8f),
        shadowOffsetX = 1f,
        shadowOffsetY = 2f,
        shadowBlur = 2f,
    )

    private companion object {
        const val NODES = 200
        const val SHAPE_NODES = 64
        const val CLIP_NODES = 32
        const val WIDTH = 800
        const val HEIGHT = 600
        const val WARMUP = 200
        const val FRAMES = 200
        const val CHAIN_WALK_CEILING = 200L
        const val DROP_SHADOW_CEILING = 4_800L
        const val SHAPE_CLIP_CEILING = 24_000L
        const val BACKDROP_CEILING = 7_600L
    }
}
