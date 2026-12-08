/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.io

import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class WasmArrayBufferCopyTest {
    @Test
    fun roundTripsEmptyUnalignedAndAlignedLengths() {
        val lengths = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 11, 16, 4096)
        for (length in lengths) {
            val expected = ByteArray(length) { ((it * 31) - 64).toByte() }
            val buffer = expected.toArrayBuffer()
            assertEquals(length, buffer.byteLength, "byteLength mismatch for length $length")
            // Verify raw little-endian byte placement inside the JS ArrayBuffer directly.
            val rawView = Int8Array(buffer)
            for (i in 0 until length) {
                assertEquals(expected[i], rawView[i], "Raw buffer byte mismatch at index $i (length $length)")
            }
            assertContentEquals(expected, buffer.copyToByteArray(), "Round-trip mismatch for length $length")
        }
    }

    @Test
    fun preservesEverySignedByteValueInBothDirections() {
        val allBytes = ByteArray(256) { (it - 128).toByte() }
        val viaWordWrite = allBytes.toArrayBuffer()
        assertContentEquals(allBytes, viaWordWrite.copyToByteArray())

        // Also build an ArrayBuffer byte-by-byte to validate copyToByteArray independently of toArrayBuffer.
        val byteWritten = Int8Array(allBytes.size)
        for (i in allBytes.indices) byteWritten[i] = allBytes[i]
        assertContentEquals(allBytes, byteWritten.buffer.copyToByteArray())
    }

    @Test
    fun roundTripsMultiMegabyteUnalignedBuffer() {
        val length = 2 * 1024 * 1024 + 3 // 2 MiB + 3 tail bytes
        val expected = ByteArray(length) { i -> ((i * 73) xor (i ushr 11)).toByte() }
        val buffer = expected.toArrayBuffer()
        assertEquals(length, buffer.byteLength)
        val actual = buffer.copyToByteArray()
        assertContentEquals(expected, actual)
    }
}
