/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.texture

import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Building a mip chain allocates its levels and little else. The box filter runs once per output texel of every
 * level, and it used to build two ranges per texel and walk an iterator over each to count it, which on a phone was
 * the largest single source of garbage while a scene's textures loaded.
 *
 * Measured on this host for a 256 x 256 RGBA texture, whose levels below the base hold 87,380 bytes: 3,058,840 bytes
 * a chain before, 87,912 after, the same in every window.
 */
class MipChainAllocationTest {
    @Test
    fun aChainAllocatesItsLevelsAndNoRangePerTexel() {
        val base = TextureAsset(ByteArray(SIDE * SIDE * CHANNELS) { it.toByte() }, width = SIDE, height = SIDE)
        var chain = emptyList<TextureAsset>()

        val reading = readAllocation(unitsPerWindow = 1) { chain = base.mipChain() }

        val levels = chain.drop(1).sumOf { it.data.size.toLong() }
        println("PERF mipChain ${SIDE}x$SIDE levels=$levels B: $reading")
        assertEquals(LEVEL_BYTES, levels)
        assertAllocatesAtMost(reading, LEVEL_BYTES + SLACK_BYTES, "a ${SIDE}x$SIDE mip chain")
    }

    private companion object {
        const val SIDE = 256
        const val CHANNELS = 4

        // The levels below the base: a third of its 262,144 bytes, rounded down a level at a time.
        const val LEVEL_BYTES = 87_380L

        // The level objects, their list and the arrays' headers: far below one small object for each of the chain's
        // 21,845 texels.
        const val SLACK_BYTES = 16 * 1024L
    }
}
