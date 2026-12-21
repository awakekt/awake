/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.game

import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.mutableStateOf
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class OverlayWindowPlacesTest {

    @Test
    fun inMemoryStoreSavesLoadsClearsAndBumpsVersionOnlyOnActualRemoval() {
        val store = InMemoryOverlayWindowPlaceStore()
        assertEquals(0, store.version)
        assertNull(store.load("inventory"))

        store.save("inventory", OverlayWindowPlace(12f, 24f))
        assertEquals(OverlayWindowPlace(12f, 24f), store.load("inventory"))
        assertEquals(0, store.version)

        store.clear("missing")
        assertEquals(0, store.version, "clearing absent id must not bump version")

        store.clear("inventory")
        assertNull(store.load("inventory"))
        assertEquals(1, store.version)

        store.save("a", OverlayWindowPlace(1f, 2f))
        store.save("b", OverlayWindowPlace(3f, 4f))
        store.clearAll()
        assertNull(store.load("a"))
        assertNull(store.load("b"))
        assertEquals(2, store.version)

        store.clearAll()
        assertEquals(2, store.version, "clearing empty store must not bump version")
    }

    @Test
    fun scopedByIsolatesProfilesAndChangesVersionWhenPrefixChanges() {
        val backing = InMemoryOverlayWindowPlaceStore()
        val profile = mutableStateOf<String?>("desktop:")
        val scoped = backing.scopedBy { profile.value }

        scoped.save("bag", OverlayWindowPlace(100f, 50f))
        assertEquals(OverlayWindowPlace(100f, 50f), scoped.load("bag"))
        assertEquals(OverlayWindowPlace(100f, 50f), backing.load("desktop:bag"))

        val desktopVersion = scoped.version
        profile.value = "compact:"
        assertNotEquals(desktopVersion, scoped.version)
        assertNull(scoped.load("bag"), "compact profile must not read desktop position")

        scoped.save("bag", OverlayWindowPlace(10f, 12f))
        profile.value = null
        assertNull(scoped.load("bag"))
        profile.value = "desktop:"
        assertEquals(OverlayWindowPlace(100f, 50f), scoped.load("bag"))
    }

    @Test
    fun localOverlayWindowPlaceStoreProvidesRememberedStore() {
        val host = ComposeHost()
        var firstSeen: OverlayWindowPlaceStore? = null
        var secondSeen: OverlayWindowPlaceStore? = null
        host.frame(FrameInput(100, 100)) {
            val remembered = rememberOverlayWindowPlaceStore()
            CompositionLocalProvider(LocalOverlayWindowPlaceStore provides remembered) {
                firstSeen = LocalOverlayWindowPlaceStore.current
            }
        }
        host.frame(FrameInput(100, 100)) {
            val remembered = rememberOverlayWindowPlaceStore()
            CompositionLocalProvider(LocalOverlayWindowPlaceStore provides remembered) {
                secondSeen = LocalOverlayWindowPlaceStore.current
            }
        }
        assertSame(firstSeen, secondSeen)
    }
}
