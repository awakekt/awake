/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.render.texture

import kotlin.test.Test
import kotlin.test.assertEquals

class MipChainTest {

    @Test
    fun chainEndsAtOneByOneAndHalvesEachLevel() {
        val base = TextureAsset(ByteArray(8 * 4 * 4), width = 8, height = 4)
        val chain = base.mipChain()

        assertEquals(listOf(8 to 4, 4 to 2, 2 to 1, 1 to 1), chain.map { it.width to it.height })
    }

    @Test
    fun boxFilterAveragesFourSourceTexelsIntoOne() {
        val data = byteArrayOf(
            0, 0, 0, -1, (-1).toByte(), (-1).toByte(), (-1).toByte(), -1,
            (-1).toByte(), (-1).toByte(), (-1).toByte(), -1, 0, 0, 0, -1,
        )
        val base = TextureAsset(data, width = 2, height = 2)
        val chain = base.mipChain()

        assertEquals(1, chain[1].width)
        assertEquals(1, chain[1].height)
        val averaged = chain[1].data[0].toInt() and 0xFF
        assertEquals(127, averaged, "averaging 0 and 255 twice each should land on 127")
    }

    /** Layers are downsampled apart: a layer's mips never average in its neighbour. */
    @Test
    fun eachArrayLayerGetsItsOwnChain() {
        val layerBytes = 4 * 4 * 4
        val asset = TextureAsset(ByteArray(layerBytes * 2) { if (it < layerBytes) 10 else 200.toByte() }, 4, 4, layerCount = 2)

        val chain = asset.mipChain()

        assertEquals(listOf(4, 2, 1), chain.map { it.width })
        chain.forEach { level ->
            assertEquals(2, level.layerCount)
            assertEquals(10, level.data[level.layerOffset(0)].toInt() and 0xFF)
            assertEquals(200, level.data[level.layerOffset(1)].toInt() and 0xFF)
        }
    }

    @Test
    fun mipChainWithSkipDropsTopLevelsWithoutBuildingIntermediates() {
        val data = ByteArray(16 * 8 * 4) { index ->
            when (index % 4) {
                0 -> 80.toByte()
                1 -> 160.toByte()
                2 -> 40.toByte()
                else -> (-1).toByte()
            }
        }
        val base = TextureAsset(data, width = 16, height = 8)

        val skip0 = base.mipChain(mipSkip = 0)
        assertEquals(listOf(16 to 8, 8 to 4, 4 to 2, 2 to 1, 1 to 1), skip0.map { it.width to it.height })

        val skip1 = base.mipChain(mipSkip = 1)
        assertEquals(listOf(8 to 4, 4 to 2, 2 to 1, 1 to 1), skip1.map { it.width to it.height })

        val skip2 = base.mipChain(mipSkip = 2)
        assertEquals(listOf(4 to 2, 2 to 1, 1 to 1), skip2.map { it.width to it.height })
        assertEquals(80, skip2.first().data[0].toInt() and 0xFF)
        assertEquals(160, skip2.first().data[1].toInt() and 0xFF)
        assertEquals(40, skip2.first().data[2].toInt() and 0xFF)

        // Clamped by TextureSampling.MAX_MIP_SKIP (2).
        val skip5 = base.mipChain(mipSkip = 5)
        assertEquals(skip2.map { it.width to it.height }, skip5.map { it.width to it.height })

        // Nearest never skips top levels.
        val nearest = base.copy(filtering = TextureFiltering.Nearest).mipChain(mipSkip = 2)
        assertEquals(listOf(16 to 8, 8 to 4, 4 to 2, 2 to 1, 1 to 1), nearest.map { it.width to it.height })
    }

    @Test
    fun mipChainWithSkipPreservesPerLayerIsolation() {
        val layerBytes = 8 * 8 * 4
        val asset = TextureAsset(
            ByteArray(layerBytes * 2) { if (it < layerBytes) 24 else 216.toByte() },
            width = 8,
            height = 8,
            layerCount = 2,
        )
        val chain = asset.mipChain(mipSkip = 2)
        assertEquals(listOf(2, 1), chain.map { it.width })
        chain.forEach { level ->
            assertEquals(2, level.layerCount)
            assertEquals(24, level.data[level.layerOffset(0)].toInt() and 0xFF)
            assertEquals(216, level.data[level.layerOffset(1)].toInt() and 0xFF)
        }
    }

    /**
     * Every texel of a level is the plain average of its source block, at a size that halves unevenly: the filter's
     * blocks are bounds it steps itself, and must cover what a straight average over the same block does.
     */
    @Test
    fun everyLevelIsTheAverageOfItsSourceBlocksAtAnOddSize() {
        val pixels = ByteArray(13 * 7 * 4) { ((it * 31 + it / 7) and 0xFF).toByte() }
        val base = TextureAsset(pixels, width = 13, height = 7)

        val chain = base.mipChain()

        assertEquals(listOf(13 to 7, 6 to 3, 3 to 1, 1 to 1), chain.map { it.width to it.height })
        for (level in 1 until chain.size) {
            assertEquals(averaged(chain[level - 1], chain[level]).toList(), chain[level].data.toList(), "level $level")
        }
        // Skipping levels averages straight from the base, in one pass.
        val skipped = base.mipChain(mipSkip = 2).first()
        assertEquals(averaged(base, skipped).toList(), skipped.data.toList())
    }

    /** [target]'s texels as a straight average of [source]'s blocks, one channel at a time. */
    private fun averaged(source: TextureAsset, target: TextureAsset): ByteArray {
        val out = ByteArray(target.width * target.height * 4)
        for (y in 0 until target.height) {
            for (x in 0 until target.width) {
                for (channel in 0 until 4) {
                    val rows = block(y, source.height, target.height)
                    val columns = block(x, source.width, target.width)
                    val sum = rows.sumOf { sy ->
                        columns.sumOf { sx -> source.data[(sy * source.width + sx) * 4 + channel].toInt() and 0xFF }
                    }
                    out[(y * target.width + x) * 4 + channel] = (sum / (rows.count() * columns.count())).toByte()
                }
            }
        }
        return out
    }

    /** The source texels along one axis that output texel [index] covers: at least one, never past the edge. */
    private fun block(index: Int, sourceSize: Int, targetSize: Int): IntRange {
        val first = index * sourceSize / targetSize
        return first until ((index + 1) * sourceSize / targetSize).coerceIn(first + 1, sourceSize)
    }
}
