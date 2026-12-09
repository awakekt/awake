/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Allocation gates for #2011:
 * - [BinaryReader] indexed reads (`read*LeAt`) must allocate 0 bytes per read instead of creating
 *   a temporary `BinaryReader(bytes, offset)` wrapper on every call.
 * - [parseJsonFloatArray] must decode a 16,384-float JSON array into one `FloatArray` without
 *   allocating per-element `String` tokens.
 */
class BinaryReaderAndJsonFloatAllocationTest {

    @Test
    fun binaryReaderIndexedReadsAllocateNothing() {
        val bytes = ByteArray(64) { (it * 31 + 7).toByte() }
        val reader = BinaryReader(bytes)
        var sink = 0L

        val reading = readAllocation(unitsPerWindow = 500) {
            sink += reader.readShortLeAt(0)
            sink += reader.readUnsignedShortLeAt(2)
            sink += reader.readIntLeAt(4)
            sink += reader.readUnsignedIntLeAt(8)
            sink += reader.readFloatLeAt(12).toRawBits()
        }

        println("PERF BinaryReader.read*LeAt: $reading (sink=$sink)")
        assertAllocatesNothing(reading, "BinaryReader indexed little-endian reads")
    }

    @Test
    fun parseJsonFloatArrayAllocatesNoPerElementStrings() {
        val count = 16_384
        val json = buildString(count * 7) {
            append('[')
            for (i in 0 until count) {
                if (i > 0) append(',')
                append(((i % 199) - 99) * 0.25f)
            }
            append(']')
        }
        var parsed: FloatArray? = null

        val reading = readAllocation(unitsPerWindow = 1) {
            parsed = parseJsonFloatArray(json)
        }

        val result = assertNotNull(parsed)
        assertEquals(count, result.size)
        println("PERF parseJsonFloatArray ($count floats): $reading")
        // Output FloatArray is 65,536 B; allow modest slab-builder wrapper overhead while catching
        // any per-element String allocation (~48 B * 16,384 = ~786 KiB).
        assertAllocatesAtMost(reading, count.toLong() * 4L + 8_192L, "parseJsonFloatArray($count floats)")
    }
}
