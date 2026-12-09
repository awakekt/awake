/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.shaderpack

import com.awakekt.awake.core.math.ClipSpace
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Verifies every skinned vertex shader (single, textured, instanced, fast-tier simple-lit,
 * shadowed, and shadow-depth casters) emits the wave-uniform Dual-Quaternion Skinning (DQS) branch
 * alongside the standard Linear Blend Skinning (LBS) fallback.
 */
class DualQuaternionSkinningShaderTest {
    @Test
    fun allSkinnedShadersEmitWaveUniformDqsAndLbsBranches() {
        val shaders = listOf(
            "SkinnedShader" to SkinnedShader,
            "SkinnedTexturedShader" to SkinnedTexturedShader,
            "SkinnedInstancedShader" to SkinnedInstancedShader,
            "SkinnedSimpleLitTexturedShader" to skinnedSimpleLitTexturedShader(),
            "SkinnedInstancedLitShadowShader(Vulkan)" to skinnedInstancedLitShadowShader(ClipSpace.Vulkan),
            "SkinnedInstancedLitShadowShader(WebGpu)" to skinnedInstancedLitShadowShader(ClipSpace.WebGpu),
            "SkinnedShadowDepthShader" to SkinnedShadowDepthShader,
            "SkinnedTexturedShadowDepthShader" to SkinnedTexturedShadowDepthShader,
            "SkinnedMaskedTexturedDepthShader" to SkinnedMaskedTexturedDepthShader,
            "SkinnedInstancedShadowDepthShader" to SkinnedInstancedShadowDepthShader,
            "SkinnedInstancedTexturedShader" to SkinnedInstancedTexturedShader,
            "SkinnedInstancedSimpleLitTexturedShader" to skinnedInstancedSimpleLitTexturedShader(),
            "SkinnedInstancedTexturedShadowDepthShader" to SkinnedInstancedTexturedShadowDepthShader,
            "SkinnedInstancedMaskedTexturedDepthShader" to SkinnedInstancedMaskedTexturedDepthShader,
        )
        for ((name, def) in shaders) {
            val wgsl = def.emitWgsl()
            assertTrue(wgsl.contains("skinModeFlag"), "$name should read c3.w skinModeFlag once")
            assertTrue(wgsl.contains("skinModeFlag < 0.0"), "$name should guard DQS behind wave-uniform sentinel")
            assertTrue(wgsl.contains("skinModeFlag >= 0.0"), "$name should preserve standard LBS fallback")
            assertTrue(wgsl.contains("dqInvLen"), "$name should normalize blended dual quaternion")
            assertTrue(wgsl.contains("dqS1"), "$name should apply shortest-arc antipodality sign alignment")
        }
    }
}
