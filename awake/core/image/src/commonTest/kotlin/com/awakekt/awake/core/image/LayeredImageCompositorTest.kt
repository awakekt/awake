/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.image

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LayeredImageCompositorTest {

    @Test
    fun solidFillAndNormalAlphaBlendProduceExpectedRgba() {
        val image = LayeredImageCompositor.composite(
            width = 4,
            height = 4,
            layers = listOf(
                ImageLayer.SolidFill(r = 1f, g = 0f, b = 0f, a = 1f),
                ImageLayer.SolidFill(r = 0f, g = 0f, b = 1f, a = 1f, opacity = 0.5f),
            ),
        )
        assertEquals(4, image.width)
        assertEquals(4, image.height)
        val rgba = image.toRgba8Bytes()
        assertEquals(4 * 4 * 4, rgba.size)
        val r = rgba[0].toInt() and 0xFF
        val g = rgba[1].toInt() and 0xFF
        val b = rgba[2].toInt() and 0xFF
        val a = rgba[3].toInt() and 0xFF
        assertTrue(abs(r - 128) <= 2, "Expected ~128 red, got $r")
        assertEquals(0, g)
        assertTrue(abs(b - 128) <= 2, "Expected ~128 blue, got $b")
        assertEquals(255, a)
    }

    @Test
    fun multiplyAndScreenModesDarkenAndBrightenDeterministically() {
        val mult = LayeredImageCompositor.compositeRgba8(
            width = 2,
            height = 2,
            layers = listOf(
                ImageLayer.SolidFill(r = 0.8f, g = 0.6f, b = 0.4f),
                ImageLayer.SolidFill(r = 0.5f, g = 0.5f, b = 0.5f, blendMode = BlendMode.Multiply),
            ),
        )
        assertTrue(abs((mult[0].toInt() and 0xFF) - 102) <= 2)
        assertTrue(abs((mult[1].toInt() and 0xFF) - 77) <= 2)

        val screen = LayeredImageCompositor.compositeRgba8(
            width = 2,
            height = 2,
            layers = listOf(
                ImageLayer.SolidFill(r = 0.5f, g = 0.5f, b = 0.5f),
                ImageLayer.SolidFill(r = 0.5f, g = 0.5f, b = 0.5f, blendMode = BlendMode.Screen),
            ),
        )
        // Screen(0.5, 0.5) = 1 - 0.5*0.5 = 0.75 (~191)
        assertTrue(abs((screen[0].toInt() and 0xFF) - 191) <= 2)
    }

    @Test
    fun maskTintLayerRecolorsWhiteMaskOverSkinBaseAndScalesBilinearly() {
        // 2x2 mask: left column transparent black, right column opaque white.
        val mask = byteArrayOf(
            0, 0, 0, 0, -1, -1, -1, -1,
            0, 0, 0, 0, -1, -1, -1, -1,
        )
        val out = LayeredImageCompositor.compositeRgba8(
            width = 4,
            height = 4,
            layers = listOf(
                ImageLayer.SolidFill(r = 0.9f, g = 0.8f, b = 0.7f),
                ImageLayer.MaskTintLayer(
                    width = 2,
                    height = 2,
                    rgba8 = mask,
                    tintR = 0.1f,
                    tintG = 0.4f,
                    tintB = 0.95f,
                    opacity = 1f,
                ),
            ),
        )
        // Left edge stays skin-toned, right edge shifts cleanly toward tinted blue.
        val leftB = out[2].toInt() and 0xFF
        val rightOffset = 3 * 4
        val rightB = out[rightOffset + 2].toInt() and 0xFF
        val rightR = out[rightOffset].toInt() and 0xFF
        assertTrue(rightB > leftB + 30, "Right edge should absorb blue tint ($rightB vs $leftB)")
        assertTrue(rightR < 100, "Right edge red should drop under blue mask tint, got $rightR")
    }

    @Test
    fun uvDecalPlacesMarkOnlyInsideTargetRegion() {
        val decal = ByteArray(2 * 2 * 4) { idx ->
            when (idx % 4) {
                0 -> 255.toByte()
                1 -> 0
                2 -> 0
                else -> 255.toByte()
            }
        }
        val out = LayeredImageCompositor.compositeRgba8(
            width = 16,
            height = 16,
            layers = listOf(
                ImageLayer.SolidFill(r = 0f, g = 0f, b = 0f, a = 1f),
                ImageLayer.UvDecalLayer(
                    width = 2,
                    height = 2,
                    rgba8 = decal,
                    placement = DecalPlacement(centerU = 0.5f, centerV = 0.5f, scaleU = 0.25f, scaleV = 0.25f),
                ),
            ),
        )
        val cornerR = out[0].toInt() and 0xFF
        val centerOffset = (8 * 16 + 8) * 4
        val centerR = out[centerOffset].toInt() and 0xFF
        assertEquals(0, cornerR, "Corner outside decal footprint must remain untouched")
        assertEquals(255, centerR, "Center inside decal footprint must receive red decal")
    }
}
