/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PngEncoderTest {

    @Test
    fun encodesValidPngHeaderAndRoundTripsBitExactThroughDecoder() {
        val canvas = RgbaCanvas(19, 13)
        StrokeBrushRasterizer.dab(
            canvas,
            centerX = 9f,
            centerY = 6f,
            brush = BrushSpec(radiusPx = 4f, colorRgb = 0xE63946, hardness = 0.8f, opacity = 0.85f),
        )
        StrokeBrushRasterizer.dab(
            canvas,
            centerX = 3f,
            centerY = 10f,
            brush = BrushSpec(radiusPx = 2f, colorRgb = 0x38BDF8, hardness = 1f, opacity = 1f),
        )

        val pngBytes = PngEncoder.encodeRgba8(canvas.width, canvas.height, canvas.rgba8)
        assertTrue(pngBytes.size > 32)
        assertEquals(0x89.toByte(), pngBytes[0])
        assertEquals('P'.code.toByte(), pngBytes[1])
        assertEquals('N'.code.toByte(), pngBytes[2])
        assertEquals('G'.code.toByte(), pngBytes[3])

        if (canDecodeImageBlocking) {
            val decoded = decodeImageBlocking(pngBytes)
            try {
                assertEquals(canvas.width, decoded.width)
                assertEquals(canvas.height, decoded.height)
                assertContentEquals(canvas.rgba8, decoded.toRgba8Bytes())
            } finally {
                decoded.close()
            }
        }
    }

    @Test
    fun encodesMultiBlockImageExceedingSingleStoredDeflateChunk() {
        // 160x160x4 = 102,400 bytes -> spans two 65,535-byte stored deflate blocks.
        val canvas = RgbaCanvas(160, 160)
        StrokeBrushRasterizer.floodFill(canvas, 0, 0, colorRgb = 0x224466, alpha = 0.75f)
        val pngBytes = PngEncoder.encode(canvas.toDecodedImage())

        if (canDecodeImageBlocking) {
            val decoded = decodeImageBlocking(pngBytes)
            try {
                assertEquals(160, decoded.width)
                assertEquals(160, decoded.height)
                assertContentEquals(canvas.rgba8, decoded.toRgba8Bytes())
            } finally {
                decoded.close()
            }
        }
    }
}
