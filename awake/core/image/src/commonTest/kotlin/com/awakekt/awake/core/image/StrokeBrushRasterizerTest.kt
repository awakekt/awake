/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StrokeBrushRasterizerTest {

    @Test
    fun hardDabPaintsCenterAndLeavesOutsideTransparent() {
        val canvas = RgbaCanvas(32, 32)
        val brush = BrushSpec(radiusPx = 4f, colorRgb = 0xFF3366, hardness = 1f, opacity = 1f)
        val dirty = StrokeBrushRasterizer.dab(canvas, 16f, 16f, brush)

        assertFalse(dirty.isEmpty)
        assertTrue(dirty.minX <= 12 && dirty.maxX >= 20)
        assertEquals(0xFFFF3366.toInt(), StrokeBrushRasterizer.sampleArgb(canvas, 16, 16))
        assertEquals(0, StrokeBrushRasterizer.sampleArgb(canvas, 0, 0))
    }

    @Test
    fun mirrorXStampsSymmetricallyAcrossHorizontalCenter() {
        val canvas = RgbaCanvas(32, 32)
        val brush = BrushSpec(radiusPx = 2f, colorRgb = 0x00CCFF, hardness = 1f, mirrorX = true)
        StrokeBrushRasterizer.dab(canvas, 6f, 16f, brush)

        assertEquals(0xFF00CCFF.toInt(), StrokeBrushRasterizer.sampleArgb(canvas, 6, 16))
        assertEquals(0xFF00CCFF.toInt(), StrokeBrushRasterizer.sampleArgb(canvas, 25, 16))
    }

    @Test
    fun strokeInterpolatesContinuousLineAndEraseClearsAlpha() {
        val canvas = RgbaCanvas(32, 32)
        val paint = BrushSpec(radiusPx = 2f, colorRgb = 0x44AA22, hardness = 1f)
        val dirty = StrokeBrushRasterizer.stroke(canvas, 4f, 16f, 28f, 16f, paint)
        assertTrue(dirty.width >= 25)
        for (x in 5..27) {
            val alpha = (StrokeBrushRasterizer.sampleArgb(canvas, x, 16) ushr 24) and 0xFF
            assertEquals(255, alpha)
        }

        val erase = BrushSpec(radiusPx = 3f, hardness = 1f, opacity = 1f, mode = BrushMode.Erase)
        StrokeBrushRasterizer.dab(canvas, 16f, 16f, erase)
        val erasedAlpha = (StrokeBrushRasterizer.sampleArgb(canvas, 16, 16) ushr 24) and 0xFF
        assertEquals(0, erasedAlpha)
    }

    @Test
    fun floodFillRespectsPaintedBarrierAndCompositesIntoLayeredCompositor() {
        val canvas = RgbaCanvas(16, 16)
        val wall = BrushSpec(radiusPx = 1f, colorRgb = 0x111111, hardness = 1f)
        StrokeBrushRasterizer.stroke(canvas, 8f, 0f, 8f, 15f, wall)

        val dirty = StrokeBrushRasterizer.floodFill(canvas, 2, 8, colorRgb = 0xE6B89C, alpha = 1f)
        assertFalse(dirty.isEmpty)
        assertEquals(0xFFE6B89C.toInt(), StrokeBrushRasterizer.sampleArgb(canvas, 2, 8))
        assertEquals(0, StrokeBrushRasterizer.sampleArgb(canvas, 13, 8))

        val composited = LayeredImageCompositor.composite(
            16,
            16,
            listOf(
                ImageLayer.SolidFill(0f, 0f, 1f, 1f),
                canvas.asBitmapLayer(),
            ),
        )
        val bytes = composited.toRgba8Bytes()
        val leftOff = (8 * 16 + 2) * 4
        assertEquals(0xE6, bytes[leftOff].toInt() and 0xFF)
    }

    @Test
    fun strokeUvMapsNormalizedCoordinatesToCanvasBounds() {
        val canvas = RgbaCanvas(20, 20)
        val brush = BrushSpec(radiusPx = 2f, colorRgb = 0xAA00FF, hardness = 1f)
        StrokeBrushRasterizer.strokeUv(canvas, 0.5f, 0.5f, 0.5f, 0.5f, brush)
        val alpha = (StrokeBrushRasterizer.sampleArgb(canvas, 10, 10) ushr 24) and 0xFF
        assertEquals(255, alpha)
    }
}
