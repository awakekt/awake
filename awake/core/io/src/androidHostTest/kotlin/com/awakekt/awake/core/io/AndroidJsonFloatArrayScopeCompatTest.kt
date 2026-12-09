/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Verifies Android desktop-compat JVM bridge for `JsonFloatArrayScope_desktopKt`. */
class AndroidJsonFloatArrayScopeCompatTest {
    /**
     * Ensures pure-JVM modules compiled against `io-desktop` (whose inlined
     * [withExtractedJsonFloatArrays] calls reference `JsonFloatArrayScope_desktopKt`) share the
     * Android [ThreadLocal] scope cleanly at runtime and pass R8 verification.
     */
    @Test
    fun desktopCompatBridgeSharesAndroidThreadLocalScope() {
        val compatClass = Class.forName("com.awakekt.awake.core.io.JsonFloatArrayScope_desktopKt")
        val getter = compatClass.getMethod("getExtractedJsonFloatArrays")
        val setter = compatClass.getMethod("setExtractedJsonFloatArrays", List::class.java)
        val payload = listOf(floatArrayOf(1f, 2f, 3f))
        try {
            assertNull(getter.invoke(null))
            setter.invoke(null, payload)
            assertSame(payload, getter.invoke(null))
            assertSame(payload, currentExtractedJsonFloatArrays())
        } finally {
            setter.invoke(null, null)
        }
        assertNull(currentExtractedJsonFloatArrays())
    }
}
