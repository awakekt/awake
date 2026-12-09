/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan.renderer

import com.awakekt.awake.render.imagepass.ImagePassSource
import com.awakekt.awake.render.passes2d.DrawRun
import com.awakekt.awake.render.passes2d.UiRun
import com.awakekt.awake.render.renderer.UiTargetCompositeMode
import com.awakekt.awake.vulkan.material.Material
import com.awakekt.awake.vulkan.texture.OffscreenRenderTarget
import com.awakekt.awake.vulkan.ui.DynamicMesh

/**
 * Deferred offscreen UI pass queued by `drawUiToTexture` / `compositeUiTargets` so it records
 * inline into the presented frame's command buffer instead of blocking CPU-GPU pipelining on
 * `vkWaitForFence(Long.MAX_VALUE)`.
 */
internal sealed class PendingOffscreenUiPass {
    abstract val outputTarget: OffscreenRenderTarget
    abstract fun referencesTarget(target: OffscreenRenderTarget): Boolean
    abstract fun referencesMaterial(imageViewHandle: Long, material: Material?): Boolean

    class DrawUi(
        override val outputTarget: OffscreenRenderTarget,
        val runs: List<UiRun<DynamicMesh>>,
        val frameIndex: Int,
    ) : PendingOffscreenUiPass() {
        override fun referencesTarget(target: OffscreenRenderTarget): Boolean {
            if (outputTarget === target) return true
            val targetView = target.colorImageView
            return runs.any { run ->
                when (run) {
                    is DrawRun.TextureRun -> targetView != 0L && run.primitives.any {
                        (it.texture as? Material)?.imageViewHandle == targetView
                    }
                    is DrawRun.ImagePassRun -> run.chain.steps.any { step ->
                        step.inputs.any { (it.source as? ImagePassSource.RenderTargetColor)?.target === target }
                    }
                    else -> false
                }
            }
        }

        override fun referencesMaterial(imageViewHandle: Long, material: Material?): Boolean =
            runs.any { run ->
                run is DrawRun.TextureRun && run.primitives.any { primitive ->
                    val mat = primitive.texture as? Material ?: return@any false
                    (material != null && mat === material) || (imageViewHandle != 0L && mat.imageViewHandle == imageViewHandle)
                }
            }
    }

    class Composite(
        val destination: OffscreenRenderTarget,
        val source: OffscreenRenderTarget,
        override val outputTarget: OffscreenRenderTarget,
        val mode: UiTargetCompositeMode,
        val frameIndex: Int,
    ) : PendingOffscreenUiPass() {
        override fun referencesTarget(target: OffscreenRenderTarget): Boolean =
            destination === target || source === target || outputTarget === target

        override fun referencesMaterial(imageViewHandle: Long, material: Material?): Boolean =
            imageViewHandle != 0L && (
                source.colorImageView == imageViewHandle ||
                    destination.colorImageView == imageViewHandle ||
                    outputTarget.colorImageView == imageViewHandle
                )
    }
}
