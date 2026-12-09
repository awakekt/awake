/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan

import com.awakekt.awake.asset.shaderpack.PackShaderSets
import com.awakekt.awake.asset.shaderpack.skinnedInstancedSimpleLitTexturedShader
import com.awakekt.awake.asset.shaderpack.skinnedInstancedSimpleLitTexturedSolidShader
import com.awakekt.awake.asset.shaders.aslShaderSet
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies every textured skinned-instanced (`PositionNormalColorUvSkin`) color, solid Early-Z,
 * mobile SimpleLit, no-deposit, opaque depth, and masked depth WGSL shader translates cleanly
 * through Naga into valid SPIR-V bytecode.
 */
class SkinnedInstancedTexturedSpirvTest {
    @Test
    fun allTexturedSkinnedInstancedShaderSetsCompileToValidSpirv() = runBlocking {
        val sets = listOf(
            "SkinnedInstancedTextured" to PackShaderSets.SkinnedInstancedTextured,
            "SkinnedInstancedTextured.solidOpaque" to assertNotNull(PackShaderSets.SkinnedInstancedTextured.solidOpaque),
            "SkinnedInstancedTexturedNoDeposit" to PackShaderSets.SkinnedInstancedTexturedNoDeposit,
            "SkinnedInstancedTexturedNoDeposit.solidOpaque" to
                assertNotNull(PackShaderSets.SkinnedInstancedTexturedNoDeposit.solidOpaque),
            "SkinnedInstancedTexturedSimpleLit" to PackShaderSets.SkinnedInstancedTexturedSimpleLit,
            "SkinnedInstancedTexturedSimpleLit.solidOpaque" to
                assertNotNull(PackShaderSets.SkinnedInstancedTexturedSimpleLit.solidOpaque),
            "SkinnedInstancedTexturedSimpleLitDeposit" to aslShaderSet(skinnedInstancedSimpleLitTexturedShader(includeSurfaceDeposit = true)),
            "SkinnedInstancedTexturedSimpleLitDepositSolid" to
                aslShaderSet(skinnedInstancedSimpleLitTexturedSolidShader(includeSurfaceDeposit = true)),
            "SkinnedInstancedTexturedShadowDepth" to PackShaderSets.SkinnedInstancedTexturedShadowDepth,
            "SkinnedInstancedMaskedTexturedShadowDepth" to PackShaderSets.SkinnedInstancedMaskedTexturedShadowDepth,
        )
        for ((name, set) in sets) {
            val pair = packShaderPair(set)
            assertTrue(pair.vertex.size >= 4, "$name SPIR-V must be non-empty")
            assertEquals(0x03, pair.vertex[0].toInt() and 0xFF, "$name SPIR-V magic byte 0")
            assertEquals(0x02, pair.vertex[1].toInt() and 0xFF, "$name SPIR-V magic byte 1")
            assertEquals(0x23, pair.vertex[2].toInt() and 0xFF, "$name SPIR-V magic byte 2")
            assertEquals(0x07, pair.vertex[3].toInt() and 0xFF, "$name SPIR-V magic byte 3")
        }
    }
}
