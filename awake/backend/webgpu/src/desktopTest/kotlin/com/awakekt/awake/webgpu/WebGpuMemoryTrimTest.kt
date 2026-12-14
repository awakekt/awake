/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.core.text.font.UiFonts
import com.awakekt.awake.webgpu.renderer.Renderer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.awakekt.awake.render.renderer.Renderer as ContractRenderer

/**
 * Verifies WebGPU `Renderer.trimMemory()` evicts cached UI font bindings, `uiRunCache`, and
 * retained render bundles while remaining ready for subsequent draws.
 */
class WebGpuMemoryTrimTest {
    @Test
    fun trimMemoryEvictsFontBindingsUiRunCacheAndReuploadsCleanly() = webGpuHeadlessScene().use { session ->
        val renderer = session.renderer as Renderer
        val target = renderer.createRenderTarget(SIZE, SIZE)
        val fontA = UiFonts.bitmap()
        val fontB = UiFonts.trueSans()
        val primitives = listOf(
            UiDrawPrimitive.Glyph(4f, 4f, 12f, 12f, 0f, 0f, 1f, 1f, Color.White, font = fontA),
            UiDrawPrimitive.Glyph(4f, 20f, 12f, 12f, 0f, 0f, 1f, 1f, Color.White, font = fontB),
        )
        try {
            renderer.drawUiToTexture(target, primitives, fontA)
            val glyphPipeline = requireNotNull(renderer.uiGlyphRenderPipeline)
            assertEquals(2, glyphPipeline.fontBindingCount, "both drawn fonts should have uploaded bindings")

            // Populate uiRunCache via drawUi, then clear uiRuns via an empty drawUi call before trim.
            val quad = listOf(UiDrawPrimitive.Quad(0f, 0f, 16f, 16f, Color.White))
            repeat(2) { renderer.drawUi(quad, null) }
            assertNotNull(renderer.uiRunCache.find(quad, Renderer.MAX_UI_QUADS))
            renderer.drawUi(emptyList(), null)
            assertTrue(renderer.uiRuns.isEmpty())

            val contractRenderer: ContractRenderer = renderer
            contractRenderer.trimMemory()

            assertEquals(0, glyphPipeline.fontBindingCount, "trimMemory() must evict unused font bindings")
            assertNull(renderer.uiRunCache.find(quad, Renderer.MAX_UI_QUADS), "trimMemory() must clear uiRunCache")
            assertEquals(0, renderer.retainedBundles.passCount, "trimMemory() must release retained render bundles")

            // Drawing again after trimMemory() re-uploads the active font cleanly.
            renderer.drawUiToTexture(target, listOf(primitives.first()), fontA)
            assertEquals(1, glyphPipeline.fontBindingCount)
        } finally {
            target.destroy()
        }
    }

    private companion object {
        const val SIZE = 64
    }
}
