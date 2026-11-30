/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.input

internal actual class InputLock {
    actual inline fun <T> withLock(action: () -> T): T = synchronized(this, action)
}
