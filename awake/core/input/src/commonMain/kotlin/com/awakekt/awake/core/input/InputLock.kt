/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.input

/**
 * Re-entrant mutual-exclusion lock guarding [Input]'s mutable accumulator across threads
 * (for example, Android UI-thread input callbacks racing the dedicated render thread's
 * [Input.updateSnapshot]).
 */
internal expect class InputLock() {
    inline fun <T> withLock(action: () -> T): T
}
