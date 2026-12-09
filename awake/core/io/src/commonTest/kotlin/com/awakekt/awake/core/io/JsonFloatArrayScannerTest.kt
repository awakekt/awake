/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class JsonFloatArrayScannerTest {

    @Test
    fun parseJsonFloatArrayMatchesStandardFloatBitForBit() {
        val tokens = listOf(
            "0",
            "-0",
            "0.0",
            "-0.0",
            "1",
            "-42",
            "16777216",
            "0.25",
            "-1.5",
            "3.1415927",
            "12345.678",
            "0.000125",
            "1e-5",
            "-2.5E+3",
            "1.23e-20",
            "9.87e22",
            "1.5e-38",
            "3.4028235e38",
            "-3.4028235e38",
            "0.1234567890123456789",
            "1.4e-45",
            "1.17549435e-38",
            "0.10000000149011612",
            "9999999999999999.0",
        )
        val json = tokens.joinToString(prefix = "[ ", postfix = " ]", separator = ", ")
        val parsed = assertNotNull(parseJsonFloatArray(json))
        assertEquals(tokens.size, parsed.size)
        for (i in tokens.indices) {
            val expected = tokens[i].toFloat()
            assertEquals(
                expected.toRawBits(),
                parsed[i].toRawBits(),
                "bit mismatch for token '${tokens[i]}': expected $expected, got ${parsed[i]}",
            )
        }
    }

    @Test
    fun parseJsonFloatArrayHandlesEmptyAndMultiSlabArrays() {
        assertContentEquals(FloatArray(0), assertNotNull(parseJsonFloatArray("[]")))
        assertContentEquals(FloatArray(0), assertNotNull(parseJsonFloatArray(" [ \n\t\r ] ")))

        val count = 40_000
        val expected = FloatArray(count) { ((it % 251) - 125) * 0.125f }
        val json = buildString(count * 8) {
            append('[')
            for (i in expected.indices) {
                if (i > 0) append(',')
                append(expected[i])
            }
            append(']')
        }
        val parsed = assertNotNull(parseJsonFloatArray(json))
        assertContentEquals(expected, parsed)
    }

    @Test
    fun parseJsonFloatArrayRejectsMalformedInput() {
        assertNull(parseJsonFloatArray(""))
        assertNull(parseJsonFloatArray("[1, 2,]"))
        assertNull(parseJsonFloatArray("[1, \"two\"]"))
        assertNull(parseJsonFloatArray("[1, 2"))
        assertNull(parseJsonFloatArray("[01]"))
        assertNull(parseJsonFloatArray("[+1]"))
        assertNull(parseJsonFloatArray("[1] extra"))
        assertNull(parseJsonFloatArray("[NaN]"))
        assertNull(parseJsonFloatArray("[Infinity]"))
        assertNull(parseJsonFloatArray("[1e999]"))
    }

    @Test
    fun extractJsonFloatArraysFindsMatchingObjectsRegardlessOfKeyOrderAndIgnoresOthers() {
        val json = """
            {
              "note": "{\"component\":\"terrain\",\"samples\":[9,9,9]}",
              "other": {"component": "mesh", "samples": [99.0, 100.0]},
              "components": [
                {"component": "terrain", "width": 2, "depth": 2, "samples": [0.0, 1.5, -2.25, 3.0]},
                {"samples": [4.5, 5.5, 6.5, 7.5], "width": 2, "depth": 2, "component": "terrain"}
              ]
            }
        """.trimIndent()

        val extracted = assertNotNull(extractJsonFloatArrays(json, "component", "terrain", "samples"))
        assertEquals(2, extracted.arrays.size)
        assertContentEquals(floatArrayOf(0.0f, 1.5f, -2.25f, 3.0f), extracted.arrays[0])
        assertContentEquals(floatArrayOf(4.5f, 5.5f, 6.5f, 7.5f), extracted.arrays[1])
        // Non-terrain samples and string literals remain untouched.
        assertEquals(true, extracted.rewrittenJson.contains("\"samples\": [99.0, 100.0]"))
        assertEquals(true, extracted.rewrittenJson.contains("\\\"samples\\\":[9,9,9]"))
        assertEquals(true, extracted.rewrittenJson.contains("[-3.4028235e38,0]"))
        assertEquals(true, extracted.rewrittenJson.contains("[-3.4028235e38,1]"))
    }

    @Test
    fun extractJsonFloatArraysSortsNestedMatchingObjectsInDocumentOrder() {
        val json = """
            {
              "component": "terrain",
              "samples": [1.0, 2.0],
              "nested": {
                "component": "terrain",
                "samples": [3.0, 4.0]
              }
            }
        """.trimIndent()

        val extracted = assertNotNull(extractJsonFloatArrays(json, "component", "terrain", "samples"))
        assertEquals(2, extracted.arrays.size)
        assertContentEquals(floatArrayOf(1.0f, 2.0f), extracted.arrays[0])
        assertContentEquals(floatArrayOf(3.0f, 4.0f), extracted.arrays[1])
    }

    @Test
    fun extractJsonFloatArraysReturnsNullOnNoMatchOrMalformedArray() {
        assertNull(extractJsonFloatArrays("""{"component":"mesh","samples":[1,2]}""", "component", "terrain", "samples"))
        assertNull(
            extractJsonFloatArrays(
                """{"component":"terrain","samples":[1.0, "bad"]}""",
                "component",
                "terrain",
                "samples",
            ),
        )
    }

    @Test
    fun withExtractedJsonFloatArraysRestoresOuterScopeEvenOnThrow() {
        assertNull(currentExtractedJsonFloatArrays())
        val outer = listOf(floatArrayOf(1f))
        val inner = listOf(floatArrayOf(2f))
        withExtractedJsonFloatArrays(outer) {
            assertEquals(outer, currentExtractedJsonFloatArrays())
            assertFailsWith<IllegalStateException> {
                withExtractedJsonFloatArrays(inner) {
                    assertEquals(inner, currentExtractedJsonFloatArrays())
                    error("boom")
                }
            }
            assertEquals(outer, currentExtractedJsonFloatArrays())
        }
        assertNull(currentExtractedJsonFloatArrays())
    }
}
