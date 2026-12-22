/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.color

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ColorContrastTest {
    @Test
    fun blackAndWhiteHaveMaximumTwentyOneToOneContrast() {
        assertEquals(0f, Color.Black.relativeLuminance(), 1e-4f)
        assertEquals(1f, Color.White.relativeLuminance(), 1e-4f)
        assertEquals(21f, Color.Black.contrastRatio(Color.White), 1e-3f)
        assertEquals(21f, Color.White.contrastRatio(Color.Black), 1e-3f)
        assertEquals(1f, Color.Black.contrastRatio(Color.Black), 1e-4f)
    }

    @Test
    fun isLightDistinguishesLightAndDarkSurfaces() {
        assertTrue(Color.White.isLight)
        assertTrue(Color.fromHex("#E8DEC8").isLight)
        assertFalse(Color.Black.isLight)
        assertFalse(Color.fromHex("#181A20").isLight)
    }

    @Test
    fun meetsWcagThresholdsForNormalAndLargeText() {
        val darkSurface = Color.fromHex("#121318")
        val crispInk = Color.fromHex("#F2EFE9")
        val midGray = Color.fromHex("#686B74")

        assertTrue(crispInk.meetsContrastAA(darkSurface))
        assertTrue(crispInk.meetsContrastAAA(darkSurface))
        assertTrue(midGray.meetsContrastAA(darkSurface, largeText = true))
        assertFalse(midGray.meetsContrastAA(darkSurface, largeText = false))
    }
}
