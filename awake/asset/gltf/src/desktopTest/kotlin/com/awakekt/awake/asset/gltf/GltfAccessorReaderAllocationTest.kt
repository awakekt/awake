/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.asset.gltf

import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.readAllocation
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Allocation gate for #2011: reading glTF accessors (`floats`, `indices`, `joints`, normalized
 * `UNSIGNED_SHORT` UVs) must allocate the returned primitive arrays and tiny layout metadata, not
 * one `BinaryReader` per component.
 */
class GltfAccessorReaderAllocationTest {

    @Test
    fun accessorReadsAllocateOnlyOutputArraysAndSmallMetadata() {
        val fixture = buildFixture(VERTEX_COUNT)
        val expectedOutputBytes =
            VERTEX_COUNT.toLong() * 3L * 4L + // VEC3 FLOAT positions
                VERTEX_COUNT.toLong() * 4L + // SCALAR UNSIGNED_SHORT -> IntArray indices
                VERTEX_COUNT.toLong() * 4L * 4L + // VEC4 UNSIGNED_BYTE -> IntArray joints
                VERTEX_COUNT.toLong() * 2L * 4L // VEC2 normalized UNSIGNED_SHORT -> FloatArray UVs

        var checksum = 0
        val reading = readAllocation(unitsPerWindow = 1) {
            val reader = GltfAccessorReader(fixture.document, listOf(fixture.bytes), GltfReadContext(GltfLimits.Default))
            val positions = reader.floats(0, components = 3, referrer = "POSITION")
            val indices = reader.indices(1, vertexCount = VERTEX_COUNT, referrer = "indices")
            val joints = reader.joints(2, referrer = "JOINTS_0")
            val uvs = reader.floats(3, components = 2, referrer = "TEXCOORD_0")
            checksum = positions.size + indices.size + joints.size + uvs.size
        }

        assertEquals(VERTEX_COUNT * (3 + 1 + 4 + 2), checksum)
        println("PERF GltfAccessorReader ($VERTEX_COUNT verts, output=$expectedOutputBytes B): $reading")
        // Before #2011, 40,960 components allocated ~983 KiB of temporary BinaryReader objects on top of output arrays.
        assertAllocatesAtMost(
            reading,
            expectedOutputBytes + SLACK_BYTES,
            "GltfAccessorReader decoding $VERTEX_COUNT vertices",
        )
    }

    @Test
    fun tightlyPackedFloatsAndUnsignedDecodersReturnExactValues() {
        val fixture = buildFixture(8)
        val reader = GltfAccessorReader(fixture.document, listOf(fixture.bytes), GltfReadContext(GltfLimits.Default))
        val positions = reader.floats(0, components = 3, referrer = "POSITION")
        val indices = reader.indices(1, vertexCount = 8, referrer = "indices")
        val joints = reader.joints(2, referrer = "JOINTS_0")
        val uvs = reader.floats(3, components = 2, referrer = "TEXCOORD_0")

        for (v in 0 until 8) {
            assertEquals(v * 0.5f, positions[v * 3])
            assertEquals(-v * 0.25f, positions[v * 3 + 1])
            assertEquals(1.0f + v, positions[v * 3 + 2])
            assertEquals(v, indices[v])
            assertEquals(v % 4, joints[v * 4])
            assertEquals((v + 1) % 4, joints[v * 4 + 1])
            assertEquals(v / 65535f, uvs[v * 2], 1e-6f)
        }
    }

    private class Fixture(val document: GltfDocument, val bytes: ByteArray)

    private fun buildFixture(vertexCount: Int): Fixture {
        val posBytes = vertexCount * 3 * 4
        val idxBytes = vertexCount * 2
        val jointBytes = vertexCount * 4
        val uvBytes = vertexCount * 2 * 2
        val posOffset = 0
        val idxOffset = posOffset + posBytes
        val jointOffset = idxOffset + idxBytes
        val uvOffset = jointOffset + jointBytes
        val buffer = ByteArray(uvOffset + uvBytes)

        for (v in 0 until vertexCount) {
            putFloatLe(buffer, posOffset + (v * 3) * 4, v * 0.5f)
            putFloatLe(buffer, posOffset + (v * 3 + 1) * 4, -v * 0.25f)
            putFloatLe(buffer, posOffset + (v * 3 + 2) * 4, 1.0f + v)

            putShortLe(buffer, idxOffset + v * 2, v)

            buffer[jointOffset + v * 4] = (v % 4).toByte()
            buffer[jointOffset + v * 4 + 1] = ((v + 1) % 4).toByte()
            buffer[jointOffset + v * 4 + 2] = ((v + 2) % 4).toByte()
            buffer[jointOffset + v * 4 + 3] = ((v + 3) % 4).toByte()

            putShortLe(buffer, uvOffset + v * 4, v and 0xFFFF)
            putShortLe(buffer, uvOffset + v * 4 + 2, (vertexCount - 1 - v) and 0xFFFF)
        }

        val doc = GltfDocument(
            buffers = listOf(GltfBuffer(byteLength = buffer.size)),
            bufferViews = listOf(
                GltfBufferView(buffer = 0, byteOffset = posOffset, byteLength = posBytes),
                GltfBufferView(buffer = 0, byteOffset = idxOffset, byteLength = idxBytes),
                GltfBufferView(buffer = 0, byteOffset = jointOffset, byteLength = jointBytes),
                GltfBufferView(buffer = 0, byteOffset = uvOffset, byteLength = uvBytes),
            ),
            accessors = listOf(
                GltfAccessor(bufferView = 0, componentType = 5126, count = vertexCount, type = "VEC3"),
                GltfAccessor(bufferView = 1, componentType = 5123, count = vertexCount, type = "SCALAR"),
                GltfAccessor(bufferView = 2, componentType = 5121, count = vertexCount, type = "VEC4"),
                GltfAccessor(bufferView = 3, componentType = 5123, count = vertexCount, type = "VEC2", normalized = true),
            ),
        )
        return Fixture(doc, buffer)
    }

    private fun putFloatLe(dst: ByteArray, offset: Int, value: Float) {
        val bits = value.toRawBits()
        dst[offset] = (bits and 0xFF).toByte()
        dst[offset + 1] = ((bits ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((bits ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((bits ushr 24) and 0xFF).toByte()
    }

    private fun putShortLe(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private companion object {
        const val VERTEX_COUNT = 4_096
        const val SLACK_BYTES = 16 * 1024L
    }
}
