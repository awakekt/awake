/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

import kotlin.jvm.JvmInline

/**
 * Zero-allocation 32-bit flag set backed by a primitive [Int].
 *
 * Replaces hand-rolled `and` / `or` / `xor` / `.inv()` bitmask operations across game state,
 * protocol packets, filter masks, and persistence migrations without allocating boxed collections
 * in per-frame ECS or networking loops.
 *
 * @property raw Underlying 32-bit integer mask.
 */
@JvmInline
value class BitFlags(val raw: Int = 0) {
    /** True when no bits are set. */
    val isEmpty: Boolean get() = raw == 0

    /** True when at least one bit is set. */
    val isNotEmpty: Boolean get() = raw != 0

    /** Number of set bits (`0..32`). */
    val count: Int get() = raw.countOneBits()

    /**
     * Returns whether any bit in [mask] is set.
     *
     * @param mask Non-zero bit mask to test.
     * @return True when [mask] is non-zero and shares at least one set bit with [raw].
     */
    fun has(mask: Int): Boolean = mask != 0 && (raw and mask) != 0

    /**
     * Returns whether every bit in [mask] is set.
     *
     * @param mask Bit mask whose bits must all be present.
     * @return True when all bits in [mask] are set in [raw].
     */
    fun hasAll(mask: Int): Boolean = (raw and mask) == mask

    /**
     * Returns a copy with every bit in [mask] enabled.
     *
     * @param mask Bit mask to add.
     * @return Updated [BitFlags] containing [mask].
     */
    fun set(mask: Int): BitFlags = BitFlags(raw or mask)

    /**
     * Returns a copy with every bit in [mask] cleared.
     *
     * @param mask Bit mask to remove.
     * @return Updated [BitFlags] without [mask].
     */
    fun clear(mask: Int): BitFlags = BitFlags(raw and mask.inv())

    /**
     * Returns a copy with every bit in [mask] flipped.
     *
     * @param mask Bit mask to invert.
     * @return Updated [BitFlags] with [mask] toggled.
     */
    fun toggle(mask: Int): BitFlags = BitFlags(raw xor mask)

    /**
     * Returns a copy with [mask] explicitly enabled or disabled.
     *
     * @param mask Bit mask to update.
     * @param enabled True to set [mask], false to clear it.
     * @return Updated [BitFlags].
     */
    fun with(mask: Int, enabled: Boolean): BitFlags = if (enabled) set(mask) else clear(mask)

    /**
     * Returns a copy clamped to only bits allowed by [validMask].
     *
     * @param validMask Mask of valid bits to retain.
     * @return Updated [BitFlags] with out-of-range bits cleared.
     */
    fun clamp(validMask: Int): BitFlags = BitFlags(raw and validMask)

    /** Factory helpers and constants for [BitFlags]. */
    companion object {
        /** Empty flag set (`0`). */
        val EMPTY: BitFlags = BitFlags(0)

        /**
         * Returns the single-bit mask for [index].
         *
         * @param index Zero-based bit index in `0..31`.
         * @return Primitive mask `1 shl index`.
         */
        fun bitOf(index: Int): Int {
            require(index in 0 until Int.SIZE_BITS) { "Bit index out of range 0..31: $index" }
            return 1 shl index
        }

        /**
         * Returns a contiguous mask covering the lowest [bitCount] bits.
         *
         * @param bitCount Number of lowest bits to enable, in `0..32`.
         * @return `0` for `0`, `-1` for `32`, or `(1 shl bitCount) - 1`.
         */
        fun fullMask(bitCount: Int): Int {
            require(bitCount in 0..Int.SIZE_BITS) { "Bit count out of range 0..32: $bitCount" }
            return when (bitCount) {
                0 -> 0
                Int.SIZE_BITS -> -1
                else -> (1 shl bitCount) - 1
            }
        }
    }
}
