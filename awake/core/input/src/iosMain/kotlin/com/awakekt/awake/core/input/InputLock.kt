/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.input

import platform.Foundation.NSRecursiveLock

internal actual class InputLock {
    private val lock = NSRecursiveLock()

    internal fun acquire() {
        lock.lock()
    }

    internal fun release() {
        lock.unlock()
    }

    actual inline fun <T> withLock(action: () -> T): T {
        acquire()
        try {
            return action()
        } finally {
            release()
        }
    }
}
