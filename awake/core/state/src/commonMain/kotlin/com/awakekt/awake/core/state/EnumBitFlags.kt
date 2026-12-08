/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.state

/**
 * Returns the single-bit mask for [entry]'s ordinal (`0..31`).
 *
 * @param entry Enum constant whose ordinal selects the bit index.
 * @return Primitive mask `1 shl entry.ordinal`.
 */
fun BitFlags.Companion.bitOf(entry: Enum<*>): Int = bitOf(entry.ordinal)

/**
 * Returns whether the bit for [entry]'s ordinal is set.
 *
 * @param entry Enum constant whose ordinal selects the bit to test.
 * @return True when [entry]'s bit is enabled.
 */
fun BitFlags.has(entry: Enum<*>): Boolean = has(BitFlags.bitOf(entry))

/**
 * Returns a copy with [entry]'s ordinal bit enabled.
 *
 * @param entry Enum constant whose ordinal selects the bit to enable.
 * @return Updated [BitFlags] with [entry] set.
 */
fun BitFlags.set(entry: Enum<*>): BitFlags = set(BitFlags.bitOf(entry))

/**
 * Returns a copy with [entry]'s ordinal bit cleared.
 *
 * @param entry Enum constant whose ordinal selects the bit to clear.
 * @return Updated [BitFlags] with [entry] cleared.
 */
fun BitFlags.clear(entry: Enum<*>): BitFlags = clear(BitFlags.bitOf(entry))

/**
 * Returns a copy with [entry]'s ordinal bit flipped.
 *
 * @param entry Enum constant whose ordinal selects the bit to invert.
 * @return Updated [BitFlags] with [entry] toggled.
 */
fun BitFlags.toggle(entry: Enum<*>): BitFlags = toggle(BitFlags.bitOf(entry))

/**
 * Returns a copy with [entry]'s ordinal bit explicitly enabled or disabled.
 *
 * @param entry Enum constant whose ordinal selects the bit to update.
 * @param enabled True to set [entry]'s bit, false to clear it.
 * @return Updated [BitFlags].
 */
fun BitFlags.with(entry: Enum<*>, enabled: Boolean): BitFlags = with(BitFlags.bitOf(entry), enabled)
