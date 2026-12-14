/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.webgpu.renderer

import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.render.passes2d.DrawRun
import com.awakekt.awake.webgpu.ui.UiRenderPipeline
import com.awakekt.awake.webgpu.ui.trimFontBindings
import com.awakekt.awake.webgpu.ui.trimMaterialBindGroups

/**
 * Reclaims cached UI staging runs, unused UI font atlases and bind groups, textured-UI bind
 * groups, transient image-pass targets, unused image-pass textures, and retained render bundles
 * without disturbing caller-owned meshes, materials, or textures.
 */
internal fun Renderer.performTrimMemory() {
    uiRunCache.clear()
    val activeFonts = collectActiveUiFonts()
    // Decorated glyphs borrow atlases from uiGlyphRenderPipeline, so trim them first.
    uiDecoratedGlyphRenderPipeline?.trimFontBindings(activeFonts)
    uiGlyphRenderPipeline?.trimFontBindings(activeFonts)
    uiTextureRenderPipelines.values.forEach(UiRenderPipeline::trimMaterialBindGroups)
    imagePassExecutor.releaseTransientTargets()
    if (uiRuns.isEmpty() && imagePassTextures.isNotEmpty()) {
        imagePassTextures.values.forEach(textureResources::release)
        imagePassTextures.clear()
    }
    retainedBundles.destroy()
}

private fun Renderer.collectActiveUiFonts(): Set<UiFont> {
    if (uiRuns.isEmpty()) return emptySet()
    val fonts = HashSet<UiFont>()
    for (i in 0 until uiRuns.size) {
        val run = uiRuns[i]
        if (run is DrawRun.GlyphRun) {
            fonts.add(run.font)
        }
    }
    return fonts
}
