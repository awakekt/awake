/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.readAllocation
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Correctness and allocation gate for #2011: [readStreamExact] reads known-length resources into
 * one exact-sized [ByteArray] without doubling and copying through a `ByteArrayOutputStream`.
 */
class ResourceExactReadAllocationTest {

    @Test
    fun readStreamExactHandlesExactShortLongZeroAndChunkedStreams() {
        val payload = ByteArray(1_024) { (it * 13 + 5).toByte() }

        assertContentEquals(payload, readStreamExact(ByteArrayInputStream(payload), payload.size))
        assertContentEquals(payload, readStreamExact(ByteArrayInputStream(payload), payload.size + 512))
        assertContentEquals(payload, readStreamExact(ByteArrayInputStream(payload), payload.size - 300))
        assertContentEquals(ByteArray(0), readStreamExact(ByteArrayInputStream(ByteArray(0)), 0))
        assertContentEquals(payload, readStreamExact(ByteArrayInputStream(payload), 0))
        assertContentEquals(payload, readStreamExact(ChunkedStream(payload, maxChunk = 97), payload.size))
    }

    @Test
    fun readStreamExactAllocatesSingleTargetArrayWhenLengthIsKnown() {
        val payload = ByteArray(PAYLOAD_BYTES) { it.toByte() }
        var read: ByteArray = ByteArray(0)

        val reading = readAllocation(unitsPerWindow = 1) {
            read = readStreamExact(ByteArrayInputStream(payload), PAYLOAD_BYTES)
        }

        assertEquals(PAYLOAD_BYTES, read.size)
        println("PERF readStreamExact ($PAYLOAD_BYTES B): $reading")
        // ByteArrayInputStream (~32 B) + exact ByteArray (65,536 B), well below ByteArrayOutputStream's ~196 KiB.
        assertAllocatesAtMost(reading, PAYLOAD_BYTES.toLong() + SLACK_BYTES, "readStreamExact($PAYLOAD_BYTES B)")
    }

    private class ChunkedStream(
        private val data: ByteArray,
        private val maxChunk: Int,
    ) : InputStream() {
        private var cursor = 0

        override fun read(): Int = if (cursor >= data.size) -1 else data[cursor++].toInt() and 0xFF

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cursor >= data.size) return -1
            val count = minOf(len, maxChunk, data.size - cursor)
            data.copyInto(b, off, cursor, cursor + count)
            cursor += count
            return count
        }
    }

    private companion object {
        const val PAYLOAD_BYTES = 64 * 1024
        const val SLACK_BYTES = 4 * 1024L
    }
}
