/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BitFlagsTest {
    private enum class SampleFlag { Alpha, Beta, Gamma, Delta }

    @Test
    fun setClearToggleAndWithOperateCleanly() {
        val empty = BitFlags.EMPTY
        assertTrue(empty.isEmpty)
        assertFalse(empty.isNotEmpty)
        assertEquals(0, empty.count)
        assertFalse(empty.has(0))

        val flags = empty.set(SampleFlag.Alpha).with(SampleFlag.Gamma, true)
        assertTrue(flags.isNotEmpty)
        assertEquals(2, flags.count)
        assertTrue(flags.has(SampleFlag.Alpha))
        assertFalse(flags.has(SampleFlag.Beta))
        assertTrue(flags.has(SampleFlag.Gamma))
        assertTrue(flags.hasAll(BitFlags.bitOf(SampleFlag.Alpha) or BitFlags.bitOf(SampleFlag.Gamma)))
        assertFalse(flags.hasAll(BitFlags.bitOf(SampleFlag.Alpha) or BitFlags.bitOf(SampleFlag.Beta)))

        val toggled = flags.toggle(SampleFlag.Alpha).toggle(SampleFlag.Beta)
        assertFalse(toggled.has(SampleFlag.Alpha))
        assertTrue(toggled.has(SampleFlag.Beta))
        assertTrue(toggled.has(SampleFlag.Gamma))
        assertEquals(2, toggled.count)

        val cleared = toggled.clear(SampleFlag.Beta).with(SampleFlag.Delta, false)
        assertEquals(BitFlags.bitOf(SampleFlag.Gamma), cleared.raw)
    }

    @Test
    fun clampFullMaskAndBoundsValidation() {
        assertEquals(0, BitFlags.fullMask(0))
        assertEquals(0x01, BitFlags.fullMask(1))
        assertEquals(0x7F, BitFlags.fullMask(7))
        assertEquals(-1, BitFlags.fullMask(32))
        assertEquals(0x7F, BitFlags(-1).clamp(BitFlags.fullMask(7)).raw)
        assertEquals(7, BitFlags(BitFlags.fullMask(7)).count)
        assertEquals(1 shl 31, BitFlags.bitOf(31))

        assertFailsWith<IllegalArgumentException> { BitFlags.bitOf(-1) }
        assertFailsWith<IllegalArgumentException> { BitFlags.bitOf(32) }
        assertFailsWith<IllegalArgumentException> { BitFlags.fullMask(-1) }
        assertFailsWith<IllegalArgumentException> { BitFlags.fullMask(33) }
    }
}
